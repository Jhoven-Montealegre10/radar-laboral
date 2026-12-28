package com.radar;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class Invitations {
    record Registration(@NotBlank @Pattern(regexp="[a-zA-Z0-9][a-zA-Z0-9._-]{2,59}") String username,
                        @NotBlank @Size(max=72) String password,
                        @NotBlank @Size(max=200) String invitation, @Valid WorkspaceApi.ProfileInput profile) {}

    private final JdbcTemplate db;
    private final Accounts accounts;
    private final SearchFilters filters;
    private final String code;
    private final boolean demo;

    Invitations(JdbcTemplate db, Accounts accounts, SearchFilters filters, @Value("${app.registration-invite}") String code,
                @Value("${app.demo}") boolean demo) {
        this.db = db;
        this.accounts = accounts;
        this.filters = filters;
        this.code = code;
        this.demo = demo;
    }

    boolean enabled() {
        return !demo && code.length() >= 24;
    }

    @PostMapping("/api/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    void register(@Valid @RequestBody Registration input) {
        if (!enabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        requireAvailableUsername(input.username());
        byte[] expected = digest(code);
        if (!MessageDigest.isEqual(expected, digest(input.invitation()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "La invitación no es válida o ya fue utilizada.");
        }
        int claimed = db.update("""
                insert into registration_invites_used(fingerprint) values (?) on conflict do nothing
                """, HexFormat.of().formatHex(expected));
        if (claimed == 0) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "La invitación no es válida o ya fue utilizada.");
        }
        try {
            long owner = db.queryForObject("""
                    insert into accounts(username,password_hash,role) values (?,?,'CANDIDATE') returning id
                    """, Long.class, Accounts.normalize(input.username()), accounts.encode(input.password()));
            if (input.profile() != null) {
                var profile = input.profile();
                db.update("insert into profiles(name,roles,email,owner_id,search_filters,ui_locale) values (?,?,?,?,cast(? as jsonb),?)",
                        profile.name().strip(), profile.roles().strip(), profile.email().strip(), owner, filters.write(profile.preferences()), WorkspaceApi.UiLocale.orDefault(profile.uiLocale()).name());
            }
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El nombre de usuario ya existe.");
        }
    }

    static void requireAvailableUsername(String username) {
        if ("demo".equals(Accounts.normalize(username))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ese nombre de usuario está reservado.");
        }
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
