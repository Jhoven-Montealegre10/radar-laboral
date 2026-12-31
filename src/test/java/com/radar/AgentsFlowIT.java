package com.radar;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

class AgentsFlowIT {
    @TempDir Path temp;
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void ranksAndAppliesForTwoProfilesWithConsentWithoutDuplicateOrUnauthorizedDelivery() throws IOException {
        var ds = new DriverManagerDataSource(System.getenv("RADAR_TEST_JDBC_URL"), "radar",
                System.getenv("RADAR_TEST_DB_PASSWORD"));
        var db = new JdbcTemplate(ds);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var rankingCalls = new AtomicInteger();
        var model = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        model.createContext("/api/chat", request -> {
            try (request) {
                var input = json.readTree(request.getRequestBody());
                String content = "Me interesa la vacante y adjunto mi hoja de vida.";
                if (input.path("format").asText().equals("json")) {
                    var jobs = json.readTree(input.path("messages").get(1).path("content").asText()).path("jobs");
                    var ordered = new ArrayList<Long>();
                    for (int i = jobs.size() - 1; i >= 0; i--) ordered.add(jobs.get(i).path("id").asLong());
                    content = json.writeValueAsString(Map.of("ids", ordered));
                    rankingCalls.incrementAndGet();
                }
                byte[] response = json.writeValueAsBytes(Map.of("message", Map.of("content", content)));
                request.getResponseHeaders().set("Content-Type", "application/json");
                request.sendResponseHeaders(200, response.length);
                request.getResponseBody().write(response);
            }
        });
        model.start();
        try {
            URI endpoint = URI.create("http://127.0.0.1:" + model.getAddress().getPort());
            var ranking = new SearchRanking(json, "radar-test", endpoint, false);
            var first = new WorkspaceApi.Match(501, "Radar Java", "Prueba", "Bogotá", "Java",
                    "https://example.invalid/501", "INDEED", List.of("Java"), 90);
            var second = new WorkspaceApi.Match(502, "Radar Lead", "Prueba", "Bogotá", "Java",
                    "https://example.invalid/502", "LINKEDIN", List.of("Java"), 80);
            assertEquals(List.of(second, first), ranking.rank(List.of(first, second), "Java", "Java"));
            tx.executeWithoutResult(status -> {
                status.setRollbackOnly();
                runPilot(db, tx, ranking, endpoint, rankingCalls);
            });
        } finally {
            model.stop(0);
        }
    }

    private void runPilot(JdbcTemplate db, TransactionTemplate tx, SearchRanking ranking,
                          URI endpoint, AtomicInteger rankingCalls) {
        long owner = account(db, "agents-flow");
        long legacyOwner = account(db, "legacy-agent-flow");
        String javaMail = "java@example.invalid";
        String leadMail = "lead@example.invalid";
        String legacyMail = "legacy@example.invalid";
        long java = profile(db, owner, "RadarJavaFixture", javaMail, 20, 20);
        long lead = profile(db, owner, "RadarLeadFixture", leadMail, 20, 20);
        long legacy = profile(db, legacyOwner, "RadarLegacyFixture", legacyMail, 6, 3);
        long disabled = profile(db, owner, "RadarDisabledFixture", "disabled@example.invalid", 0, 0);

        var destinations = new LinkedHashMap<String, Object>();
        for (int i = 1; i <= 12; i++) {
            addVacancy(db, destinations, "RadarJavaFixture", "java-" + i, "INDEED");
            addVacancy(db, destinations, "RadarLeadFixture", "lead-" + i, "COMPUTRABAJO");
        }
        for (int i = 1; i <= 4; i++) addVacancy(db, destinations, "RadarLegacyFixture", "legacy-" + i, "TIPJOBS");
        long unapproved = addVacancy(db, new LinkedHashMap<>(), "RadarJavaFixture", "unapproved", "LINKEDIN");
        long noConsent = addVacancy(db, destinations, "RadarDisabledFixture", "no-consent", "LINKEDIN");
        long shared = addVacancy(db, destinations, "RadarJavaFixture RadarLeadFixture", "shared", "LINKEDIN");
        Path config = temp.resolve("channels.json");
        try {
            json.writeValue(config.toFile(), Map.of("vacancies", destinations, "mailboxes", Map.of(
                    "agents-flow:" + javaMail, mailbox(javaMail),
                    "agents-flow:" + leadMail, mailbox(leadMail),
                    "legacy-agent-flow", mailbox(legacyMail))));
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }

        var deliveries = new ArrayList<AgentChannels.Submission>();
        var ambiguousDelivery = new AtomicBoolean();
        var channels = new AgentChannels(json, config.toString(), "radar-test", endpoint, false) {
            @Override
            void submit(Destination destination, String username, Submission job, String draft) throws IOException {
                assertEquals(Channel.EMAIL, destination.channel());
                assertEquals("employer@example.invalid", destination.recipient());
                assertTrue(draft.contains("adjunto mi hoja de vida"));
                assertArrayEquals(job.email().getBytes(StandardCharsets.UTF_8), job.resume());
                deliveries.add(job);
                if (username.equals("legacy-agent-flow") && ambiguousDelivery.compareAndSet(false, true)) {
                    throw new IOException("Entrega simulada sin confirmación");
                }
            }
        };
        assertTrue(channels.hasMailbox("agents-flow", javaMail));
        assertTrue(channels.hasMailbox("agents-flow", leadMail));
        assertFalse(channels.hasMailbox("agents-flow", legacyMail));
        var identity = new Accounts.Identity(owner, "agents-flow", "fixture", Accounts.Role.CANDIDATE, true, 0);
        var auth = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
                identity, null, identity.getAuthorities());
        var api = new AgentApi(db, channels, false);
        assertEquals(javaMail, api.settings(java, auth).email());
        assertEquals(404, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> api.settings(legacy, auth)).getStatusCode().value());

        var filters = new SearchFilters(json, db);
        var workspace = new WorkspaceApi(db, null, null, null, null, filters, null, false);
        new DailySearch(db, workspace, tx, ranking, "UTC").review();
        assertTrue(rankingCalls.get() >= 3);
        assertTrue(count(db, "select count(*) from daily_recommendations where profile_id=?", java) >= 12);
        assertTrue(count(db, "select count(*) from daily_recommendations where profile_id=?", lead) >= 12);

        var agent = new ApplicationAgent(db, tx, channels, workspace, filters);
        for (int i = 0; i < 8; i++) agent.run();
        assertEquals(20, count(db, "select count(*) from agent_attempts where owner_id=? and status='CONFIRMED'", owner));
        assertEquals(3, count(db, "select count(*) from agent_attempts where owner_id=?", legacyOwner));
        assertEquals(2, count(db, "select count(*) from agent_attempts where owner_id=? and status='CONFIRMED'", legacyOwner));
        assertEquals(1, count(db, "select count(*) from agent_attempts where owner_id=? and status='REVIEW'", legacyOwner));
        assertEquals(2, count(db, "select count(*) from applications where profile_id=? and status='SENT'", legacy));
        assertTrue(count(db, "select count(*) from agent_attempts where profile_id=?", java) > 0);
        assertTrue(count(db, "select count(*) from agent_attempts where profile_id=?", lead) > 0);
        assertEquals(0, count(db, "select count(*) from agent_attempts where profile_id=?", disabled));
        assertEquals(0, count(db, "select count(*) from agent_attempts where vacancy_id=?", unapproved));
        assertTrue(count(db, "select count(*) from agent_attempts where vacancy_id=?", shared) <= 1);
        assertEquals(23, deliveries.size());
        assertEquals(20, count(db, """
                select count(*) from applications a join profiles p on p.id=a.profile_id
                join application_history h on h.application_id=a.id join mail_outbox m on m.application_id=a.id
                where p.owner_id=? and a.status='SENT' and h.status='SENT'
                """, owner));
    }

    private static Map<String, Object> mailbox(String address) {
        return Map.of("host", "smtp.example.invalid", "port", 587, "address", address, "password", "fixture");
    }

    private static long account(JdbcTemplate db, String username) {
        return db.queryForObject("insert into accounts(username,password_hash,role) values (?,'fixture','CANDIDATE') returning id",
                Long.class, username);
    }

    private static long profile(JdbcTemplate db, long owner, String role, String email, int accountLimit, int profileLimit) {
        long id = db.queryForObject("""
                insert into profiles(name,roles,owner_id,email) values (?,?,?,?) returning id
                """, Long.class, role, role, owner, email);
        if (profileLimit > 0) db.update("""
                insert into agent_profiles(profile_id,full_name,contact_email,filename,resume,consent_max_account,consent_max_profile)
                values (?,?,?,'cv.txt',?,?,?)
                """, id, role, email, email.getBytes(StandardCharsets.UTF_8), accountLimit, profileLimit);
        return id;
    }

    private static long addVacancy(JdbcTemplate db, Map<String, Object> destinations, String title, String slug, String source) {
        String url = "https://example.invalid/agent-fixture/" + slug;
        destinations.put(url, Map.of("channel", "EMAIL", "recipient", "employer@example.invalid"));
        return db.queryForObject("""
                insert into vacancies(title,company,location,description,url,source)
                values (?,'Empresa de prueba','Bogotá','Vacante ficticia para pruebas del agente',?,?) returning id
                """, Long.class, title, url, source);
    }

    private static int count(JdbcTemplate db, String sql, long value) {
        return db.queryForObject(sql, Integer.class, value);
    }
}
