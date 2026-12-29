package com.radar;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class Accounts implements UserDetailsService {
    enum Role { SUPER_ADMIN, OPERATIONS, CANDIDATE }

    static final class Identity extends User {
        final long id;
        final long revision;
        final Role role;

        Identity(long id, String username, String hash, Role role, boolean enabled, long revision) {
            super(username, hash, enabled, true, true, true, AuthorityUtils.createAuthorityList("ROLE_" + role));
            this.id = id;
            this.role = role;
            this.revision = revision;
        }

        boolean admin() { return role == Role.SUPER_ADMIN; }
    }

    private final JdbcTemplate db;
    private final PasswordEncoder encoder;
    private final boolean demo;

    Accounts(JdbcTemplate db, PasswordEncoder encoder,
             @org.springframework.beans.factory.annotation.Value("${app.demo}") boolean demo) {
        this.db = db;
        this.encoder = encoder;
        this.demo = demo;
    }

    @Override
    public Identity loadUserByUsername(String username) {
        if (!demo && "demo".equals(normalize(username))) {
            throw new UsernameNotFoundException("Credenciales incorrectas.");
        }
        var users = db.query("select * from accounts where username=?", (rs, i) -> new Identity(
                rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"),
                Role.valueOf(rs.getString("role")), rs.getBoolean("enabled"), rs.getLong("revision")),
                normalize(username));
        if (users.isEmpty()) throw new UsernameNotFoundException("Credenciales incorrectas.");
        return users.getFirst();
    }

    static Identity identity(Authentication authentication) {
        return authentication != null && authentication.getPrincipal() instanceof Identity user ? user : null;
    }

    boolean current(Identity user) {
        if (!demo && "demo".equals(user.getUsername())) return false;
        return Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from accounts where id=? and enabled and revision=?)
                """, Boolean.class, user.id, user.revision));
    }

    boolean canAccessProfile(Identity user, long profile) {
        return Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from profiles where id=? and (owner_id=? or ?))
                """, Boolean.class, profile, user.id, user.admin()));
    }

    String encode(String password) {
        if (password == null || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Usa una contraseña de al menos 12 caracteres y hasta 72 bytes.");
        }
        return encoder.encode(password);
    }

    static String normalize(String username) {
        return username.strip().toLowerCase(Locale.ROOT);
    }
}
