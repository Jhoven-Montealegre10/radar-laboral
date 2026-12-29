package com.radar;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;

@SpringBootApplication
@EnableScheduling
public class Radar {
    public static void main(String[] args) {
        SpringApplication.run(Radar.class, args);
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, Accounts accounts, OperationsMonitor monitor,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookies) throws Exception {
        var csrfCookies = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfCookies.setCookieCustomizer(cookie -> {
            cookie.sameSite("Lax");
            if (secureCookies) cookie.secure(true);
        });
        http.headers(headers -> headers
                .frameOptions(frame -> frame.deny())
                .contentSecurityPolicy(csp -> csp.policyDirectives(
                        "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; " +
                        "img-src 'self' data:; font-src 'self'; connect-src 'self'; object-src 'none'; " +
                        "frame-ancestors 'none'; base-uri 'self'; form-action 'self'"))
                .httpStrictTransportSecurity(hsts -> hsts.requestMatcher(request -> secureCookies || request.isSecure())));
        http.addFilterBefore((request, response, chain) -> {
            var incoming = (jakarta.servlet.http.HttpServletRequest) request;
            var outgoing = (jakarta.servlet.http.HttpServletResponse) response;
            String path = incoming.getServletPath();
            if (!path.startsWith("/api/")) {
                chain.doFilter(request, response);
                return;
            }
            try {
                chain.doFilter(request, response);
            } catch (jakarta.servlet.ServletException | java.io.IOException | RuntimeException failure) {
                monitor.observe(path, incoming.getMethod(), 500);
                throw failure;
            }
            monitor.observe(path, incoming.getMethod(), outgoing.getStatus());
        }, org.springframework.security.web.header.HeaderWriterFilter.class);
        http.addFilterAfter(new RequestProtection(),
                org.springframework.security.web.header.HeaderWriterFilter.class);
        http.csrf(csrf -> csrf.csrfTokenRepository(csrfCookies)
                .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()));
        http.addFilterAfter((request, response, chain) -> {
            var path = ((jakarta.servlet.http.HttpServletRequest) request).getServletPath();
            if (path.startsWith("/swagger-ui") || path.startsWith("/v3/api-docs")) {
                var token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
                if (token != null) token.getToken();
            }
            chain.doFilter(request, response);
        }, CsrfFilter.class);
        http.addFilterBefore((request, response, chain) -> {
            var user = Accounts.identity(SecurityContextHolder.getContext().getAuthentication());
            if (user != null && !accounts.current(user)) {
                var session = ((jakarta.servlet.http.HttpServletRequest) request).getSession(false);
                if (session != null) session.invalidate();
                SecurityContextHolder.clearContext();
                if (!((jakarta.servlet.http.HttpServletRequest) request).getServletPath().equals("/api/session")) {
                    ((jakarta.servlet.http.HttpServletResponse) response).setStatus(401);
                    return;
                }
            }
            chain.doFilter(request, response);
        }, AuthorizationFilter.class);
        http.authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/index.html", "/main.js", "/styles.css", "/media/**",
                                "/error", "/api/session", "/api/login", "/api/register", "/api/recovery/reset").permitAll()
                        .requestMatchers("/api/admin/**", "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**")
                                .hasRole("SUPER_ADMIN")
                        .requestMatchers("/api/catalog/**", "/api/vacancies/refresh")
                                .hasAnyRole("SUPER_ADMIN", "OPERATIONS")
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .formLogin(login -> login.loginProcessingUrl("/api/login")
                        .successHandler((request, response, auth) -> response.setStatus(204))
                        .failureHandler((request, response, error) -> response.setStatus(401)))
                .logout(logout -> logout.logoutUrl("/api/logout").deleteCookies("JSESSIONID")
                        .logoutSuccessHandler((request, response, auth) -> response.setStatus(204)));
        return http.build();
    }

    @Bean
    ApplicationRunner seed(JdbcTemplate db, Accounts accounts, TransactionTemplate transactions,
            @Value("${app.demo}") boolean demo, @Value("${app.admin-username}") String admin,
            @Value("${app.admin-password}") String password,
            @Value("${spring.datasource.password:}") String databasePassword) {
        return args -> {
            requirePrivateDatabasePassword(demo, databasePassword);
            seedDatabase(db, accounts, transactions, demo, admin, password);
        };
    }

    static void requirePrivateDatabasePassword(boolean demo, String password) {
        if (!demo && (password.isBlank() || password.equals("radar_demo_local"))) {
            throw new IllegalStateException("Configura una DATABASE_PASSWORD propia para el modo privado.");
        }
    }

    private void seedDatabase(JdbcTemplate db, Accounts accounts, TransactionTemplate transactions,
                              boolean demo, String admin, String password) {
        transactions.executeWithoutResult(status -> {
            db.execute("select pg_advisory_xact_lock(649810126)");
            long owner;
            if (demo) {
                if (db.queryForObject("select count(*) from accounts where role='SUPER_ADMIN'", Long.class) > 0) {
                    throw new IllegalStateException("Usa una base de datos separada para la demostración.");
                }
                db.update("""
                        insert into accounts(username,password_hash,role) values ('demo',?,'CANDIDATE')
                        on conflict(username) do nothing
                        """, accounts.encode("RadarDemo-2026"));
                owner = db.queryForObject("select id from accounts where username='demo'", Long.class);
            } else {
                var administrators = db.queryForList("""
                        select id from accounts where role='SUPER_ADMIN' and enabled order by id limit 1
                        """, Long.class);
                if (administrators.isEmpty()) {
                    if (!admin.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{2,59}") || admin.equalsIgnoreCase("demo") || password.isBlank()) {
                        throw new IllegalStateException("Configura ADMIN_USERNAME y ADMIN_PASSWORD para crear el superadministrador.");
                    }
                    owner = db.queryForObject("""
                            insert into accounts(username,password_hash,role)
                            values (?,?,'SUPER_ADMIN') returning id
                            """, Long.class, Accounts.normalize(admin), accounts.encode(password));
                } else {
                    owner = administrators.getFirst();
                }
            }
            db.update("update profiles set owner_id=? where owner_id is null", owner);
            db.update("update vacancies set owner_id=? where owner_id is null and source='MANUAL'", owner);
            if (!demo) return;
            if (db.queryForObject("select count(*) from profiles where owner_id=?", Long.class, owner) == 0) {
            db.update("insert into profiles(name,roles,skills,owner_id) values (?,?,?,?),(?,?,?,?)",
                    "Desarrollo de software", "Java Backend, Full Stack", "Java, Spring Boot, PostgreSQL, Angular, Docker", owner,
                    "Liderazgo tecnológico", "Tech Lead, CTO, Director de tecnología", "Arquitectura, Liderazgo, AWS, Java, Kubernetes", owner);
            db.update("""
                    insert into vacancies(title,company,location,description,url,source) values
                    ('Senior Backend Engineer','Nébula Labs','Remoto','Java, Spring Boot, PostgreSQL, Docker y APIs REST.','https://example.com/demo/backend','DEMO'),
                    ('Tech Lead','Órbita Digital','Remoto','Liderazgo técnico, arquitectura, AWS y Java.','https://example.com/demo/lead','DEMO'),
                    ('Full Stack Developer','Estudio Norte','Bogotá · Híbrido','Angular, TypeScript, Java y PostgreSQL.','https://example.com/demo/fullstack','DEMO'),
                    ('Director de tecnología','Vector Studio','Remoto','Arquitectura, liderazgo, Kubernetes y AWS.','https://example.com/demo/director','DEMO'),
                    ('Platform Engineer','Atlas Cloud','Remoto','Docker, Kubernetes, PostgreSQL y AWS.','https://example.com/demo/platform','DEMO')
                    on conflict(url) where owner_id is null do nothing
                    """);
            db.update("""
                    insert into applications(profile_id,vacancy_id,status,notes)
                    select p.id,v.id,'SENT','Postulación de ejemplo' from profiles p cross join vacancies v
                    where p.name='Desarrollo de software' and p.owner_id=? and v.company='Nébula Labs'
                    on conflict(profile_id,vacancy_id) do nothing
                    """, owner);
            }
            db.update("""
                        update vacancies set search_facts=case company
                            when 'Nébula Labs' then '{"salaryMin":3000000,"salaryMax":5000000,"currency":"COP","contracts":["PERMANENT"],"schedules":["REMOTE"],"languages":["SPANISH"],"markets":["CO"]}'
                            when 'Órbita Digital' then '{"salaryMin":3500,"salaryMax":5000,"currency":"USD","contracts":["SERVICES"],"schedules":["REMOTE"],"languages":["ENGLISH"],"markets":["LATAM"]}'
                            when 'Estudio Norte' then '{"salaryMin":2500000,"salaryMax":4200000,"currency":"COP","contracts":["PROJECT"],"schedules":["HYBRID"],"languages":["SPANISH"],"markets":["CO"]}'
                            when 'Vector Studio' then '{"salaryMin":4200,"salaryMax":5600,"currency":"EUR","contracts":["PERMANENT"],"schedules":["HYBRID"],"languages":["SPANISH"],"markets":["ES"]}'
                            when 'Atlas Cloud' then '{"salaryMin":5000,"salaryMax":6500,"currency":"USD","contracts":["FIXED_TERM"],"schedules":["REMOTE"],"languages":["ENGLISH"],"markets":["US"]}'
                            else '{}' end::jsonb
                        where source='DEMO' and search_facts='{}'::jsonb
                        """);
        });
    }
}
