package com.radar;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

@Service
class VacancySources {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(VacancySources.class);
    private static final List<String> PARTNERS = List.of("LINKEDIN", "INDEED", "TIPJOBS", "COMPUTRABAJO");
    private static final int MAX_FEED_BYTES = 4 * 1024 * 1024;
    private static final int MAX_JOBS = 5000;
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final Environment environment;
    private final ObjectMapper mapper;
    private final RestClient http;

    record Job(String title, String company, String location, String description, String url) {}

    VacancySources(JdbcTemplate db, TransactionTemplate transactions, Environment environment, ObjectMapper mapper) {
        this.db = db;
        this.transactions = transactions;
        this.environment = environment;
        this.mapper = mapper;
        var request = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(java.net.HttpURLConnection connection, String method) throws java.io.IOException {
                super.prepareConnection(connection, method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        request.setConnectTimeout(Duration.ofSeconds(5));
        request.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().requestFactory(request).build();
    }

    boolean configured() {
        return PARTNERS.stream().anyMatch(provider -> !value(provider, "URL").isBlank());
    }

    int refreshPartners() {
        int total = 0;
        for (String provider : PARTNERS) {
            String endpoint = value(provider, "URL");
            if (endpoint.isBlank()) continue;
            try {
                URI uri = URI.create(endpoint);
                if (!validHttps(uri) || uri.getFragment() != null) throw new IllegalArgumentException("Feed inválido");
                String token = value(provider, "TOKEN");
                var request = http.get().uri(uri);
                if (!token.isBlank()) request.headers(headers -> headers.setBearerAuth(token));
                var jobs = request.exchange((incoming, response) -> {
                    if (!response.getStatusCode().is2xxSuccessful()) throw new IllegalStateException("Respuesta no exitosa");
                    byte[] bytes = response.getBody().readNBytes(MAX_FEED_BYTES + 1);
                    if (bytes.length > MAX_FEED_BYTES) throw new IllegalArgumentException("Feed demasiado grande");
                    JsonNode root = mapper.readTree(bytes);
                    JsonNode listings = root == null ? null : root.path("jobs");
                    if (listings == null || !listings.isArray() || listings.size() > MAX_JOBS) {
                        throw new IllegalArgumentException("Colección de vacantes inválida");
                    }
                    var result = new ArrayList<Job>();
                    for (JsonNode job : listings) {
                        result.add(new Job(job.path("title").asText(), job.path("company").asText(),
                                job.path("location").asText(), job.path("description").asText(), job.path("url").asText()));
                    }
                    if (!result.isEmpty() && result.stream().noneMatch(VacancySources::validJob)) {
                        throw new IllegalArgumentException("Feed sin vacantes válidas");
                    }
                    return result;
                });
                total += replace(provider, jobs);
            } catch (RuntimeException failure) {
                LOG.warn("No se pudo actualizar la fuente {} ({})", provider, failure.getClass().getSimpleName());
            }
        }
        return total;
    }

    private String value(String provider, String property) {
        return environment.getProperty(provider + "_JOB_FEED_" + property, "").strip();
    }

    static boolean isCatalogSource(String source) {
        return source.startsWith("GH:") || PARTNERS.contains(source) || source.equals("DEMO");
    }

    static boolean validJob(Job job) {
        try {
            return !job.title().isBlank() && !job.company().isBlank() && job.url().length() <= 1500
                    && validHttps(URI.create(job.url())) && canonicalUrl(job.url()).length() <= 1500;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static boolean validHttps(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
    }

    static String canonicalUrl(String value) {
        URI uri = URI.create(URI.create(value).toASCIIString());
        String query = uri.getRawQuery();
        var params = new ArrayList<String>();
        if (query != null) {
            for (String part : query.split("&")) {
                String key = part.split("=", 2)[0].toLowerCase(Locale.ROOT);
                if (!key.startsWith("utm_") && !Set.of("fbclid", "gclid", "trk", "trackingid").contains(key)) {
                    params.add(part);
                }
            }
        }
        params.sort(String::compareTo);
        String path = uri.getRawPath().replaceFirst("/+$", "");
        return "https://" + uri.getHost().toLowerCase(Locale.ROOT)
                + (uri.getPort() == -1 || uri.getPort() == 443 ? "" : ":" + uri.getPort())
                + path + (params.isEmpty() ? "" : "?" + String.join("&", params));
    }

    int replace(String source, List<Job> jobs) {
        return transactions.execute(status -> {
            db.execute("select pg_advisory_xact_lock(649810131)");
            var touched = new LinkedHashSet<>(db.queryForList(
                    "select vacancy_id from vacancy_sources where source=?", Long.class, source));
            db.update("update vacancy_sources set active=false where source=?", source);
            var imported = new LinkedHashSet<String>();
            for (Job job : jobs) {
                if (!validJob(job)) continue;
                String url = canonicalUrl(job.url());
                if (!imported.add(url)) continue;
                String title = clip(job.title(), 200), company = clip(job.company(), 160), location = clip(job.location(), 160);
                String description = clip(job.description(), 20000);
                var ids = db.queryForList("""
                        select id from vacancies
                        where owner_id is null and source <> 'DEMO' and
                          (url=? or id in (select vacancy_id from vacancy_sources where listing_url=?)
                            or (length(?) >= 80 and lower(title)=lower(?) and lower(company)=lower(?)
                                and lower(location)=lower(?) and lower(description)=lower(?)))
                        order by case when url=? then 0 else 1 end,id limit 1
                        """, Long.class, url, url, description, title, company, location, description, url);
                long id;
                if (ids.isEmpty()) {
                    id = db.queryForObject("""
                            insert into vacancies(title,company,location,description,url,source) values (?,?,?,?,?,?)
                            returning id
                            """, Long.class, title, company, location, description, url, source);
                } else {
                    id = ids.getFirst();
                    db.update("""
                            update vacancies set title=?,company=?,location=?,description=?,active=true
                            where id=? and (source=? or not active)
                              and (title,company,location,description,active) is distinct from (?,?,?,?,true)
                            """, title, company, location, description, id, source, title, company, location, description);
                }
                db.update("""
                        insert into vacancy_sources(source,listing_url,vacancy_id,active) values (?,?,?,true)
                        on conflict(source,listing_url) do update set vacancy_id=excluded.vacancy_id,active=true
                        """, source, url, id);
                touched.add(id);
            }
            for (long id : touched) {
                db.update("""
                        update vacancies v set active=x.active,
                            url=coalesce(x.listing_url,v.url), source=coalesce(x.source,v.source)
                        from (
                            select exists(select 1 from vacancy_sources s where s.vacancy_id=entry.id and s.active) as active,
                                   selected.listing_url, selected.source
                            from vacancies entry
                            left join lateral (
                                select s.listing_url,s.source from vacancy_sources s
                                where s.vacancy_id=entry.id and s.active and not exists (
                                    select 1 from vacancies other where other.owner_id is null and other.id<>entry.id
                                      and other.url=s.listing_url
                                )
                                order by (s.listing_url=entry.url) desc, (s.source=entry.source) desc,s.source,s.listing_url
                                limit 1
                            ) selected on true
                            where entry.id=?
                        ) x
                        where v.id=? and (v.active,v.url,v.source) is distinct from
                          (x.active,coalesce(x.listing_url,v.url),coalesce(x.source,v.source))
                        """, id, id);
            }
            return imported.size();
        });
    }

    private static String clip(String text, int max) {
        String value = org.springframework.web.util.HtmlUtils.htmlUnescape(text)
                .replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").strip();
        return value.codePoints().limit(max).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
}
