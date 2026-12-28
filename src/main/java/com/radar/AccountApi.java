package com.radar;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class AccountApi {
    record NewAccount(@NotBlank @Pattern(regexp="[a-zA-Z0-9][a-zA-Z0-9._-]{2,59}") String username,
                      @NotBlank @Size(max=72) String password, @NotNull Accounts.Role role) {}
    record AccountSettings(@NotNull Accounts.Role role, @NotNull Boolean enabled, @Size(max=72) String password) {}
    record OwnPassword(@NotBlank @Size(max=72) String currentPassword, @NotBlank @Size(max=72) String password) {}
    record VacancySettings(@NotNull Boolean active) {}

    private final JdbcTemplate db;
    private final boolean demo;
    private final Accounts accounts;
    private final SearchFilters filters;
    private final org.springframework.security.crypto.password.PasswordEncoder encoder;

    AccountApi(JdbcTemplate db, Accounts accounts, SearchFilters filters, org.springframework.security.crypto.password.PasswordEncoder encoder,
               @org.springframework.beans.factory.annotation.Value("${app.demo}") boolean demo) {
        this.db = db;
        this.demo = demo;
        this.accounts = accounts;
        this.filters = filters;
        this.encoder = encoder;
    }

    @GetMapping("/api/admin/users")
    List<Map<String,Object>> users(@RequestParam(defaultValue=PageWindow.DEFAULT) int limit,
                                  @RequestParam(defaultValue="0") int offset) {
        var page = new PageWindow(limit, offset);
        return db.queryForList("""
                select id,username,role,enabled,(select count(*) from profiles p where p.owner_id=a.id) as profiles
                from accounts a order by username limit ? offset ?
                """, page.limit(), page.offset());
    }

    @PostMapping("/api/admin/users")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String,Long> create(@Valid @RequestBody NewAccount input) {
        Invitations.requireAvailableUsername(input.username());
        try {
            return Map.of("id", db.queryForObject("""
                    insert into accounts(username,password_hash,role) values (?,?,?) returning id
                    """, Long.class, Accounts.normalize(input.username()), accounts.encode(input.password()), input.role().name()));
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El nombre de usuario ya existe.");
        }
    }

    @PatchMapping("/api/admin/users/{id}")
    @Transactional
    void update(@PathVariable long id, @Valid @RequestBody AccountSettings input, Authentication auth) {
        var actor = Accounts.identity(auth);
        if (id == actor.id) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Usa Configuración para cambiar tu propia contraseña.");
        }
        db.execute("select pg_advisory_xact_lock(649810126)");
        if (!accounts.current(actor)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String hash = input.password() == null || input.password().isEmpty() ? null : accounts.encode(input.password());
        WorkspaceApi.require(db.update("""
                update accounts set role=?,enabled=?,password_hash=coalesce(?, password_hash),revision=revision+1,
                    recovery_digest=case when cast(? as text) is null then recovery_digest else null end
                where id=?
                """, input.role().name(), input.enabled(), hash, hash, id) > 0);
    }

    @PatchMapping("/api/account/password")
    void password(@Valid @RequestBody OwnPassword input, Authentication auth) {
        var actor = Accounts.identity(auth);
        if (demo) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var account = accounts.loadUserByUsername(actor.getUsername());
        if (input.currentPassword().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72 ||
                !encoder.matches(input.currentPassword(), account.getPassword())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La contraseña actual es incorrecta.");
        }
        if (db.update("update accounts set password_hash=?,revision=revision+1,recovery_digest=null where id=? and revision=? and enabled",
                accounts.encode(input.password()), actor.id, actor.revision) == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La sesión cambió. Vuelve a iniciar sesión.");
        }
    }

    @GetMapping("/api/admin/overview")
    Map<String,Object> overview() {
        return db.queryForMap("""
                select (select count(*) from accounts) as users, (select count(*) from profiles) as profiles,
                (select count(*) from applications) as applications, (select count(*) from vacancies) as vacancies
                """);
    }

    @GetMapping("/api/catalog")
    List<Map<String,Object>> catalog(@RequestParam(defaultValue=PageWindow.DEFAULT) int limit,
                                    @RequestParam(defaultValue="0") int offset) {
        var page = new PageWindow(limit, offset);
        var rows = db.queryForList("""
                select id,title,company,source,not hidden as active,active as upstream_active, search_facts::text as facts
                from vacancies where owner_id is null order by id desc limit ? offset ?
                """, page.limit(), page.offset());
        rows.forEach(row -> row.computeIfPresent("facts", (key, value) -> filters.read((String) value)));
        return rows;
    }

    @PutMapping("/api/catalog/{id}/facts")
    void updateFacts(@PathVariable long id, @RequestBody SearchFilters.Options facts) {
        WorkspaceApi.require(db.update("update vacancies set search_facts=cast(? as jsonb) where id=? and owner_id is null",
                filters.write(facts), id) > 0);
    }

    @PatchMapping("/api/catalog/{id}")
    void moderate(@PathVariable long id, @Valid @RequestBody VacancySettings input) {
        WorkspaceApi.require(db.update("update vacancies set hidden=? where id=? and owner_id is null",
                !input.active(), id) > 0);
    }
}
