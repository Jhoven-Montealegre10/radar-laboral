package com.radar;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

@Service
class Integrations {
    private static final Logger LOG = LoggerFactory.getLogger(Integrations.class);
    private final JdbcTemplate db;
    private final JavaMailSender mail;
    private final TransactionTemplate transactions;
    private final String[] boards;
    private final String from;
    private final boolean demo;
    final String clientId;
    final String clientSecret;
    final String redirect;
    final RestClient http;

    Integrations(JdbcTemplate db, ObjectProvider<JavaMailSender> mail, TransactionTemplate transactions,
                 @Value("${app.greenhouse-boards}") String boards, @Value("${app.mail-from}") String from,
                 @Value("${app.demo}") boolean demo, @Value("${app.linkedin-client-id}") String clientId,
                 @Value("${app.linkedin-client-secret}") String clientSecret,
                 @Value("${app.linkedin-redirect}") String redirect) {
        this.db = db;
        this.mail = mail.getIfAvailable();
        this.transactions = transactions;
        this.boards = boards.strip().split("\\s*,\\s*");
        this.from = from;
        this.demo = demo;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirect = redirect;
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(7));
        requests.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().requestFactory(requests).build();
    }

    boolean linkedinEnabled() {
        return !demo && !clientId.isBlank() && !clientSecret.isBlank() && !redirect.isBlank();
    }

    boolean discoveryEnabled() {
        return !boards[0].isBlank();
    }

    boolean mailEnabled() {
        return mail != null && !from.isBlank();
    }

    @Scheduled(initialDelay = 2000, fixedDelay = 3600000)
    synchronized int discover() {
        int total = 0;
        for (String board : boards) {
            if (!board.matches("[a-zA-Z0-9_-]{1,80}")) continue;
            try {
                var response = http.get().uri("https://boards-api.greenhouse.io/v1/boards/{board}/jobs?content=true", board)
                        .retrieve().body(JsonNode.class);
                if (response == null || !response.path("jobs").isArray()) continue;
                total += transactions.execute(status -> {
                    String source = "GH:" + board;
                    db.update("update vacancies set active=false where source=?", source);
                    int imported = 0;
                    for (JsonNode job : response.path("jobs")) {
                        String url = job.path("absolute_url").asText();
                        if (!url.startsWith("https://") || url.length() > 1500) continue;
                        String company = job.path("company_name").asText(board);
                        String description = org.springframework.web.util.HtmlUtils.htmlUnescape(job.path("content").asText())
                                .replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").strip();
                        db.update("""
                                insert into vacancies(title,company,location,description,url,source) values (?,?,?,?,?,?)
                                on conflict(url) where owner_id is null do update set title=excluded.title,company=excluded.company,
                                  location=excluded.location,description=excluded.description,active=true
                                """, clip(job.path("title").asText(), 200), clip(company, 160),
                                clip(job.path("location").path("name").asText("Sin ubicación"), 160),
                                clip(description, 20000), url, source);
                        imported++;
                    }
                    return imported;
                });
            } catch (RuntimeException exception) {
                LOG.warn("No se pudo actualizar la bolsa {} ({})", board, exception.getClass().getSimpleName());
            }
        }
        return total;
    }

    @Scheduled(initialDelay = 10000, fixedDelay = 30000)
    void sendMail() {
        if (demo || !mailEnabled()) return;
        transactions.executeWithoutResult(status -> {
            var pending = db.queryForList("""
                    select id,recipient,body from mail_outbox where sent_at is null and attempts<6 and next_attempt<=now()
                    order by id limit 5 for update skip locked
                    """);
            for (var entry : pending) {
                try {
                    var message = new SimpleMailMessage();
                    message.setFrom(from);
                    message.setTo((String) entry.get("recipient"));
                    message.setSubject("Radar Laboral · Postulación registrada");
                    message.setText((String) entry.get("body"));
                    mail.send(message);
                } catch (org.springframework.mail.MailException exception) {
                    db.update("""
                            update mail_outbox set attempts=attempts+1,
                            next_attempt=now() + interval '1 minute' * power(2,attempts) where id=?
                            """, entry.get("id"));
                    LOG.warn("Falló envío SMTP para notificación {}", entry.get("id"));
                    continue;
                }
                db.update("update mail_outbox set sent_at=now() where id=?", entry.get("id"));
            }
        });
    }

    private static String clip(String text, int length) {
        return text.substring(0, Math.min(length, text.length()));
    }
}
