package com.radar;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class AccountRecovery {
    record Reset(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") String code,
                 @NotBlank @Size(max=72) String password) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate db;
    private final Accounts accounts;
    private final boolean demo;

    AccountRecovery(JdbcTemplate db, Accounts accounts, @Value("${app.demo}") boolean demo) {
        this.db = db;
        this.accounts = accounts;
        this.demo = demo;
    }

    @PostMapping("/api/account/recovery-code")
    Map<String, String> generate(Authentication auth) {
        if (demo) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var actor = Accounts.identity(auth);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        if (db.update("update accounts set recovery_digest=? where id=? and enabled and revision=?",
                digest(code), actor.id, actor.revision) == 0) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return Map.of("code", code);
    }

    @PostMapping("/api/recovery/reset")
    @Transactional
    Map<String, String> reset(@Valid @RequestBody Reset input) {
        if (demo) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String fingerprint = digest(input.code());
        var users = db.queryForList("""
                select username from accounts where recovery_digest=? and enabled and username<>'demo' for update
                """, String.class, fingerprint);
        if (users.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El código de recuperación no es válido o ya fue utilizado.");
        }
        db.update("""
                update accounts set password_hash=?,recovery_digest=null,revision=revision+1
                where recovery_digest=? and enabled
                """, accounts.encode(input.password()), fingerprint);
        return Map.of("username", users.getFirst());
    }

    private static String digest(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
