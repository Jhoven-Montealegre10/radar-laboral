package com.radar;

import java.util.List;
import java.util.concurrent.atomic.AtomicIntegerArray;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class OperationsMonitor {
    enum Signal {
        HTTP_ERRORS(3, "HIGH", "Errores de la API", "Revisa los logs de la aplicación y las dependencias del servicio."),
        LOGIN_FAILURES(10, "MEDIUM", "Intentos de inicio de sesión fallidos", "Contrasta el tráfico con los registros del proxy y revisa los límites de acceso."),
        RATE_LIMITS(10, "MEDIUM", "Solicitudes limitadas", "Revisa los picos de tráfico y las reglas del proxy o WAF."),
        ACCESS_DENIED(10, "MEDIUM", "Accesos rechazados", "Revisa los permisos y la actividad del proxy para descartar abuso."),
        REDIS_DOWN(2, "MEDIUM", "Redis sin respuesta", "Revisa el contenedor o servicio Redis y su conexión con la aplicación."),
        AI_FAILED(2, "MEDIUM", "Fallos al generar CV con IA", "Revisa Ollama, el modelo configurado y los logs del agente."),
        AI_QUEUE(1, "MEDIUM", "Cola de CV retrasada", "Revisa Ollama y la capacidad de procesamiento de los trabajos."),
        ADMIN_CHANGES(Integer.MAX_VALUE, "INFO", "Cambios administrativos", "Revisa los cambios si no coinciden con una operación prevista."),
        TEST(1, "INFO", "Alerta de prueba", "Confirma que el destinatario y SMTP están configurados correctamente.");

        final int threshold;
        final String severity;
        final String title;
        final String action;

        Signal(int threshold, String severity, String title, String action) {
            this.threshold = threshold;
            this.severity = severity;
            this.title = title;
            this.action = action;
        }
    }

    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(OperationsMonitor.class);
    private final AtomicIntegerArray counts = new AtomicIntegerArray(Signal.values().length);
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final StringRedisTemplate redis;
    private final boolean redisEnabled;
    private final JavaMailSender mail;
    private final String to;
    private final String from;

    OperationsMonitor(JdbcTemplate db, TransactionTemplate tx, StringRedisTemplate redis,
                      ObjectProvider<JavaMailSender> mail,
                      @Value("${app.match-cache.enabled:false}") boolean redisEnabled,
                      @Value("${app.observability.to:}") String to,
                      @Value("${app.mail-from:}") String from,
                      @Value("${app.demo}") boolean demo) {
        this.db = db;
        this.tx = tx;
        this.redis = redis;
        this.redisEnabled = redisEnabled;
        this.mail = demo ? null : mail.getIfAvailable();
        this.to = address(to);
        this.from = address(from);
    }

    private static String address(String value) {
        if (value.isBlank()) return "";
        try {
            InternetAddress result = new InternetAddress(value.strip(), true);
            result.validate();
            return result.getAddress();
        } catch (AddressException invalid) {
            LOG.warn("Una dirección de alertas SMTP es inválida.");
            return "";
        }
    }

    boolean mailConfigured() {
        return mail != null && !to.isBlank() && !from.isBlank();
    }

    void record(Signal signal) {
        counts.incrementAndGet(signal.ordinal());
    }

    void observe(String path, String method, int status) {
        if (status >= 500) record(Signal.HTTP_ERRORS);
        else if (status == 429) record(Signal.RATE_LIMITS);
        else if (status == 401 && path.equals("/api/login")) record(Signal.LOGIN_FAILURES);
        else if (status == 403) record(Signal.ACCESS_DENIED);
        else if (status >= 200 && status < 300 && path.startsWith("/api/admin/")
                && !path.startsWith("/api/admin/observability") && !method.equals("GET") && !method.equals("HEAD")) {
            record(Signal.ADMIN_CHANGES);
        }
    }

    void queueTest() {
        persist(Signal.TEST, 1);
    }

    @Scheduled(initialDelay = 15000, fixedDelay = 60000)
    void collect() {
        try {
            if (redisEnabled) {
                try {
                    if (!"PONG".equals(redis.execute((RedisCallback<String>) connection -> connection.ping()))) {
                        record(Signal.REDIS_DOWN);
                    }
                } catch (DataAccessException unavailable) {
                    record(Signal.REDIS_DOWN);
                }
            }
            if (Boolean.TRUE.equals(db.queryForObject("""
                    select exists(select 1 from resume_drafts where state in ('QUEUED','RUNNING')
                        and updated_at < now() - interval '15 minutes')
                    """, Boolean.class))) {
                record(Signal.AI_QUEUE);
            }
            for (Signal signal : Signal.values()) {
                int total = counts.getAndSet(signal.ordinal(), 0);
                if (total == 0) continue;
                try {
                    persist(signal, total);
                } catch (DataAccessException unavailable) {
                    counts.addAndGet(signal.ordinal(), total);
                    throw unavailable;
                }
            }
            db.update("delete from operations_incidents where last_seen < now() - interval '30 days'");
        } catch (DataAccessException unavailable) {
            LOG.warn("El monitor no pudo guardar el estado en PostgreSQL.");
        }
    }

    private void persist(Signal signal, int count) {
        db.update("""
                insert into operations_incidents(code, bucket, occurrences, alert_after)
                values (?, date_bin(interval '30 minutes', now(), timestamptz '2000-01-01 00:00:00+00'), ?, ?)
                on conflict (code, bucket) do update
                set occurrences = operations_incidents.occurrences + excluded.occurrences, last_seen = now()
                """, signal.name(), count, signal.threshold);
    }

    record Incident(long id, String code, String severity, String title, String action, int occurrences,
                    java.time.Instant lastSeen, String delivery) {}

    List<Incident> recent(PageWindow page) {
        return db.query("""
                select * from operations_incidents order by last_seen desc, id desc limit ? offset ?
                """, (rs, row) -> {
            Signal signal = Signal.valueOf(rs.getString("code"));
            String delivery = rs.getTimestamp("sent_at") != null ? "SENT"
                    : rs.getInt("mail_attempts") >= 4 ? "FAILED"
                    : signal == Signal.ADMIN_CHANGES || rs.getInt("occurrences") < signal.threshold ? "BELOW_THRESHOLD"
                    : mailConfigured() ? "PENDING" : "DISABLED";
            return new Incident(rs.getLong("id"), signal.name(), signal.severity, signal.title, signal.action,
                    rs.getInt("occurrences"), rs.getTimestamp("last_seen").toInstant(), delivery);
        }, page.limit(), page.offset());
    }

    @Scheduled(initialDelay = 10000, fixedDelay = 15000)
    void deliver() {
        if (!mailConfigured()) return;
        tx.executeWithoutResult(status -> db.query("""
                select id, code, occurrences from operations_incidents
                where sent_at is null and mail_attempts < 4 and occurrences >= alert_after
                  and last_seen >= now() - interval '1 day' and next_attempt <= now()
                order by id limit 1 for update skip locked
                """, (org.springframework.jdbc.core.RowCallbackHandler) row -> {
            long id = row.getLong("id");
            Signal signal = Signal.valueOf(row.getString("code"));
            var message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(to);
            message.setSubject("[Radar Laboral] " + signal.title);
            message.setText("Incidente #" + id + " · " + signal.severity + "\nEventos: "
                    + row.getInt("occurrences") + "\n" + signal.action
                    + "\nConsulta Observabilidad con tu cuenta de superadministrador.");
            try {
                mail.send(message);
                db.update("update operations_incidents set sent_at=now() where id=?", id);
            } catch (MailException failure) {
                db.update("""
                        update operations_incidents set mail_attempts=mail_attempts+1,
                            next_attempt=now() + interval '5 minutes' where id=?
                        """, id);
                LOG.warn("No se pudo entregar el correo de observabilidad para el incidente {}.", id);
            }
        }));
    }
}
