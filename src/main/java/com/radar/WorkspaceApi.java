package com.radar;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class WorkspaceApi {
    enum UiLocale {
        ES, EN, PT, FR, IT;
        static UiLocale orDefault(UiLocale locale) { return locale == null ? ES : locale; }
    }
    enum Status { SAVED, SENT, REPLIED, INTERVIEW, OFFER, SELECTED, REJECTED, CLOSED }

    record ProfileInput(@NotBlank @Size(max=100) String name, @NotBlank @Size(max=300) String roles,
                        @NotNull @Email @Size(max=254) String email, SearchFilters.Options preferences, UiLocale uiLocale) {}
    record VacancyInput(@NotBlank @Size(max=200) String title, @NotBlank @Size(max=160) String company,
                        @NotBlank @Size(max=160) String location, @NotBlank @Size(max=20000) String description,
                        @NotBlank @Size(max=1500) String url, SearchFilters.Options facts) {}
    record ApplicationInput(@Positive long vacancyId, @NotNull Status status) {}
    record UpdateInput(@NotNull Status status, @NotNull @Size(max=2000) String notes) {}
    record Match(long id, String title, String company, String location, String description, String url,
                 String source, List<String> skills, int score) {}

    private static final int USER_MATCH_CANDIDATES = 1000;
    private final JdbcTemplate db;
    private final Integrations integrations;
    private final boolean demo;
    private final Accounts accounts;
    private final ResumeCoach coach;
    private final SearchFilters searchFilters;
    private final Invitations invitations;
    private final MatchCache matchCache;
    record Viewer(long id, String username, Accounts.Role role) {}
    record Session(boolean demo, boolean linkedin, boolean discovery, boolean mail, boolean registration, Viewer user) {}

    WorkspaceApi(JdbcTemplate db, Integrations integrations, Accounts accounts, Invitations invitations, ResumeCoach coach, SearchFilters searchFilters, MatchCache matchCache, @Value("${app.demo}") boolean demo) {
        this.db = db;
        this.integrations = integrations;
        this.demo = demo;
        this.accounts = accounts;
        this.invitations = invitations;
        this.coach = coach;
        this.searchFilters = searchFilters;
        this.matchCache = matchCache;
    }

    @GetMapping("/session")
    Session session(CsrfToken token, Authentication auth) {
        token.getToken();
        var user = Accounts.identity(auth);
        return new Session(demo, user != null && integrations.linkedinEnabled(),
                user != null && integrations.discoveryEnabled(), user != null && integrations.mailEnabled() && !demo,
                invitations.enabled(), user == null ? null : new Viewer(user.id, user.getUsername(), user.role));
    }

    @GetMapping("/profiles")
    List<Map<String, Object>> profiles(Authentication auth, @RequestParam(defaultValue=PageWindow.DEFAULT) int limit,
                                       @RequestParam(defaultValue="0") int offset) {
        var page = new PageWindow(limit, offset);
        var user = Accounts.identity(auth);
        var profiles = db.queryForList("""
                select p.id,p.name,p.roles,p.email,p.cv_name,p.skills,p.linkedin_name,p.ui_locale,p.search_filters::text as preferences,a.username as owner
                from profiles p left join accounts a on p.owner_id=a.id
                where p.owner_id=? or ? order by (p.owner_id=?) desc,p.id limit ? offset ?
                """, user.id, user.admin(), user.id, page.limit(), page.offset());
        profiles.forEach(profile -> profile.computeIfPresent("preferences", (key, value) -> searchFilters.read((String) value)));
        return profiles;
    }

    @PostMapping("/profiles")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> createProfile(@Valid @RequestBody ProfileInput input, Authentication auth) {
        return Map.of("id", db.queryForObject("insert into profiles(name,roles,email,owner_id,search_filters,ui_locale) values (?,?,?,?,cast(? as jsonb),?) returning id",
                Long.class, input.name().strip(), input.roles().strip(), input.email().strip(), Accounts.identity(auth).id, searchFilters.write(input.preferences()), UiLocale.orDefault(input.uiLocale()).name()));
    }

    @PostMapping(value="/profiles/from-resume", consumes="multipart/form-data")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createFromResume(@RequestParam MultipartFile file, @RequestParam(required=false) UiLocale uiLocale, Authentication auth) throws IOException {
        String source = Resume.extract(file);
        var analysis = Resume.analyzeText(source);
        String filename = Resume.filename(file);
        String name = analysis.roles().isEmpty() ? filename.substring(0, filename.lastIndexOf('.')) : analysis.roles().getFirst();
        name = name.strip();
        if (name.isBlank()) name = "Perfil profesional";
        Long id = db.queryForObject("""
                insert into profiles(name,roles,owner_id,cv_name,skills,ui_locale)
                values (?,?,?,?,?,?) returning id
                """, Long.class, clip(name, 100), clip(String.join(", ", analysis.roles()), 300),
                Accounts.identity(auth).id, filename, String.join(", ", analysis.skills()), UiLocale.orDefault(uiLocale).name());
        coach.enqueue(id, source, analysis);
        return Map.of("id", id);
    }

    private static String clip(String value, int max) {
        return value.codePoints().limit(max).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    @PutMapping("/profiles/{id}")
    void editProfile(@PathVariable long id, @Valid @RequestBody ProfileInput input, Authentication auth) {
        requireProfile(id, auth);
        require(db.update("""
                update profiles set name=?,roles=?,email=?,search_filters=coalesce(cast(? as jsonb),search_filters),
                    ui_locale=coalesce(?,ui_locale) where id=?
                """, input.name().strip(), input.roles().strip(), input.email().strip(),
                input.preferences() == null ? null : searchFilters.write(input.preferences()),
                input.uiLocale() == null ? null : input.uiLocale().name(), id) > 0);
    }

    @PostMapping(value="/profiles/{id}/resume", consumes="multipart/form-data")
    @Transactional
    Map<String, Object> upload(@PathVariable long id, @RequestParam MultipartFile file, Authentication auth) throws IOException {
        requireProfile(id, auth);
        String source = Resume.extract(file);
        var analysis = Resume.analyzeText(source);
        var skills = analysis.skills();
        String filename = Resume.filename(file);
        require(db.update("update profiles set cv_name=?,skills=? where id=?", filename, String.join(", ", skills), id) > 0);
        db.update("delete from agent_profiles where profile_id=?", id);
        if (ownsProfile(id, auth)) coach.enqueue(id, source, analysis);
        else coach.delete(id);
        return Map.of("filename", filename, "skills", skills);
    }

    @DeleteMapping("/profiles/{id}/resume")
    @Transactional
    void removeResume(@PathVariable long id, Authentication auth) {
        requireProfile(id, auth);
        require(db.update("update profiles set cv_name='',skills='' where id=?", id) > 0);
        db.update("delete from agent_profiles where profile_id=?", id);
        coach.delete(id);
    }

    @GetMapping("/profiles/{id}/resume/draft")
    ResumeCoach.Draft resumeDraft(@PathVariable long id, Authentication auth) {
        require(ownsProfile(id, auth));
        return coach.draft(id);
    }

    @GetMapping("/profiles/{id}/resume/draft/docx")
    org.springframework.http.ResponseEntity<byte[]> downloadResumeDocx(@PathVariable long id, Authentication auth)
            throws IOException {
        require(ownsProfile(id, auth));
        var draft = coach.draft(id);
        require(List.of("READY", "BASE", "FAILED").contains(draft.state()) && !draft.text().isBlank());
        return org.springframework.http.ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=hoja-de-vida-ats.docx")
                .contentType(org.springframework.http.MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .body(ResumeDocx.write(draft.text()));
    }

    private boolean ownsProfile(long id, Authentication auth) {
        return Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from profiles where id=? and owner_id=?)
                """, Boolean.class, id, Accounts.identity(auth).id));
    }

    record ProfileActivity(long profileId, List<Match> vacancies, List<Map<String, Object>> applications,
                           List<Map<String, Object>> daily) {}

    @GetMapping("/workspace/activity")
    List<ProfileActivity> accountActivity(Authentication auth,
            @RequestParam(defaultValue="5") int profileLimit, @RequestParam(defaultValue="0") int profileOffset,
            @RequestParam(defaultValue="25") int limit, @RequestParam(defaultValue="0") int offset) {
        var profilePage = new PageWindow(profileLimit, profileOffset);
        var page = new PageWindow(limit, offset);
        if (profileLimit > 10 || limit > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Paginación inválida.");
        }
        var owner = Accounts.identity(auth);
        return db.queryForList("select id from profiles where owner_id=? order by id limit ? offset ?",
                        Long.class, owner.id, profilePage.limit(), profilePage.offset())
                .stream().map(id -> new ProfileActivity(id, page.slice(interactiveMatches(id)),
                        applications(id, auth, page.limit(), page.offset()),
                        offset == 0 ? dailyRecommendations(id, auth, 15, 0) : List.of())).toList();
    }

    @GetMapping("/profiles/{id}/matches")
    List<Match> matches(@PathVariable long id, Authentication auth,
                       @RequestParam(defaultValue=PageWindow.DEFAULT) int limit,
                       @RequestParam(defaultValue="0") int offset) {
        requireProfile(id, auth);
        return new PageWindow(limit, offset).slice(interactiveMatches(id));
    }

    List<Match> matchesForProfile(long id) {
        return matchesForProfile(id, Integer.MAX_VALUE);
    }

    private List<Match> matchesForProfile(long id, int candidates) {
        return rank(profileForMatching(id), candidates);
    }

    private List<Match> interactiveMatches(long id) {
        var profile = profileForMatching(id);
        if (!matchCache.available()) return rank(profile, USER_MATCH_CANDIDATES);

        // Fingerprint the same candidate window used for ranking without loading its text.
        String version = db.queryForObject("""
                select md5(coalesce(string_agg(id::text || ':' || revision, ',' order by id), ''))
                from (
                    select id, xmin::text as revision
                    from vacancies where active and not hidden and (owner_id is null or owner_id=?)
                    order by (owner_id is not null) desc,id desc limit ?
                ) candidates
                """, String.class, profile.get("owner_id"), USER_MATCH_CANDIDATES);
        String key = profile.get("owner_id") + ":" + id + ":" + profile.get("revision") + ":" + version;
        return matchCache.get(key, () -> rank(profile, USER_MATCH_CANDIDATES));
    }

    private Map<String, Object> profileForMatching(long id) {
        var rows = db.queryForList("""
                select roles, skills, owner_id, search_filters::text as preferences, xmin::text as revision
                from profiles where id=?
                """, id);
        require(!rows.isEmpty());
        return rows.getFirst();
    }

    private List<Match> rank(Map<String, Object> profile, int candidates) {
        var skills = Resume.split((String) profile.get("skills"));
        var roles = Resume.split((String) profile.get("roles"));
        var preferences = searchFilters.read((String) profile.get("preferences"));
        return db.query("""
                select * from vacancies where active and not hidden and (owner_id is null or owner_id=?)
                order by (owner_id is not null) desc,id desc limit ?
                """, (rs, index) -> {
            var facts = SearchFilters.withLocation(searchFilters.read(rs.getString("search_facts")), rs.getString("location"));
            if (!SearchFilters.matches(preferences, facts)) return null;
            String title = rs.getString("title");
            String description = rs.getString("description");
            var matched = skills.stream().filter(skill -> Resume.contains(title + " " + description, skill)).toList();
            boolean role = roles.stream().anyMatch(term -> Resume.contains(title, term));
            int skillScore = skills.isEmpty() ? 0 : (int) Math.round(100.0 * matched.size() / skills.size());
            int score = role ? Math.min(100, 40 + skillScore) : skillScore;
            return new Match(rs.getLong("id"), title, rs.getString("company"), rs.getString("location"),
                    description, rs.getString("url"), rs.getString("source"), matched, score);
        }, profile.get("owner_id"), candidates).stream().filter(java.util.Objects::nonNull).sorted(Comparator.comparingInt(Match::score).reversed()).toList();
    }

    @GetMapping("/profiles/{id}/daily-recommendations")
    List<Map<String, Object>> dailyRecommendations(@PathVariable long id, Authentication auth,
            @RequestParam(defaultValue="15") int limit, @RequestParam(defaultValue="0") int offset) {
        requireProfile(id, auth);
        var page = new PageWindow(limit, offset);
        var rows = db.queryForList("""
                select v.id,v.title,v.company,v.location,v.url,v.source,r.score,r.reviewed_on,
                       v.search_facts::text as facts,p.search_filters::text as preferences
                from daily_recommendations r join vacancies v on v.id=r.vacancy_id join profiles p on p.id=r.profile_id
                where r.profile_id=? and v.active and not v.hidden
                and not exists(select 1 from applications a where a.profile_id=r.profile_id and a.vacancy_id=v.id)
                order by r.priority,r.score desc,v.id desc limit ? offset ?
                """, id, page.limit(), page.offset());
        return rows.stream().filter(row -> SearchFilters.matches(searchFilters.read((String) row.remove("preferences")),
                SearchFilters.withLocation(searchFilters.read((String) row.remove("facts")), (String) row.get("location")))).toList();
    }

    @PostMapping("/vacancies")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> importVacancy(@Valid @RequestBody VacancyInput input, Authentication auth) {
        URI url;
        try {
            url = URI.create(input.url().strip());
            if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null || url.getUserInfo() != null || url.toASCIIString().length() > 1500) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Introduce un enlace HTTPS válido.");
        }
        long owner = Accounts.identity(auth).id;
        var catalog = db.queryForList("""
                select id from vacancies where owner_id is null and url=? and active and not hidden
                """, Long.class, url.toASCIIString());
        if (!catalog.isEmpty()) return Map.of("id", catalog.getFirst());
        Long id = db.queryForObject("""
                insert into vacancies(title,company,location,description,url,source,owner_id,search_facts)
                values (?,?,?,?,?,'MANUAL',?,cast(? as jsonb))
                on conflict(owner_id,url) where owner_id is not null do update set active=true,
                    search_facts=case when excluded.search_facts='{}'::jsonb then vacancies.search_facts else excluded.search_facts end
                returning id
                """, Long.class, input.title().strip(), input.company().strip(), input.location().strip(),
                input.description().strip(), url.toASCIIString(), owner, searchFilters.write(input.facts()));
        return Map.of("id", id);
    }

    @PostMapping("/vacancies/refresh")
    Map<String, Integer> refresh() {
        return Map.of("updated", integrations.discover());
    }

    @GetMapping("/profiles/{id}/applications")
    List<Map<String, Object>> applications(@PathVariable long id, Authentication auth,
            @RequestParam(defaultValue=PageWindow.DEFAULT) int limit, @RequestParam(defaultValue="0") int offset) {
        requireProfile(id, auth);
        var page = new PageWindow(limit, offset);
        return db.queryForList("""
                select a.id,a.vacancy_id,a.status,a.notes,a.updated_at,v.title,v.company,v.location,v.url,v.source
                from applications a join vacancies v on v.id=a.vacancy_id where a.profile_id=?
                order by a.updated_at desc,a.id desc limit ? offset ?
                """, id, page.limit(), page.offset());
    }

    @PostMapping("/profiles/{id}/applications")
    @Transactional
    Map<String, Object> track(@PathVariable long id, @Valid @RequestBody ApplicationInput input, Authentication auth) {
        requireProfile(id, auth);
        if (input.status() != Status.SAVED && input.status() != Status.SENT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El estado inicial debe ser guardada o enviada.");
        }
        require(Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from vacancies v join profiles p on p.id=?
                where v.id=? and v.active and not v.hidden and (v.owner_id is null or v.owner_id=p.owner_id))
                """, Boolean.class, id, input.vacancyId())));
        var ids = db.queryForList("""
                insert into applications(profile_id,vacancy_id,status) values (?,?,?)
                on conflict(profile_id,vacancy_id) do update set status=excluded.status,updated_at=now()
                where applications.status='SAVED' and excluded.status='SENT' returning id
                """, Long.class, id, input.vacancyId(), input.status().name());
        if (ids.isEmpty()) {
            return Map.of("id", db.queryForObject("select id from applications where profile_id=? and vacancy_id=?",
                    Long.class, id, input.vacancyId()));
        }
        long applicationId = ids.getFirst();
        recordHistory(applicationId);
        queueMail(id, applicationId, input.status());
        return Map.of("id", applicationId);
    }

    @PatchMapping("/profiles/{id}/applications/{applicationId}")
    @Transactional
    void update(@PathVariable long id, @PathVariable long applicationId, @Valid @RequestBody UpdateInput input, Authentication auth) {
        requireProfile(id, auth);
        var current = db.queryForList("""
                select status,notes from applications where id=? and profile_id=? for update
                """, applicationId, id);
        require(!current.isEmpty());
        var prior = current.getFirst();
        if (prior.get("status").equals(input.status().name()) && prior.get("notes").equals(input.notes())) return;
        db.update("update applications set status=?,notes=?,updated_at=now() where id=?",
                input.status().name(), input.notes(), applicationId);
        recordHistory(applicationId);
        queueMail(id, applicationId, input.status());
    }

    @GetMapping("/profiles/{id}/applications/{applicationId}/history")
    List<Map<String, Object>> history(@PathVariable long id, @PathVariable long applicationId, Authentication auth,
            @RequestParam(defaultValue=PageWindow.DEFAULT) int limit, @RequestParam(defaultValue="0") int offset) {
        requireProfile(id, auth);
        var page = new PageWindow(limit, offset);
        require(Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from applications where id=? and profile_id=?)
                """, Boolean.class, applicationId, id)));
        return db.queryForList("""
                select status,notes,recorded_at from application_history where application_id=?
                union all
                select status,notes,updated_at from applications where id=?
                  and not exists(select 1 from application_history where application_id=?)
                order by recorded_at desc limit ? offset ?
                """, applicationId, applicationId, applicationId, page.limit(), page.offset());
    }

    void recordHistory(long applicationId) {
        db.update("""
                insert into application_history(application_id,status,notes,recorded_at)
                select id,status,notes,updated_at from applications where id=?
                """, applicationId);
    }

    void queueMail(long profile, long application, Status status) {
        if (demo || status != Status.SENT) return;
        db.execute("select pg_advisory_xact_lock(649810128)");
        db.update("""
                insert into mail_outbox(application_id,recipient,body)
                select a.id,p.email,'Postulación registrada: ' || v.title || ' en ' || v.company ||
                  chr(10) || 'Perfil: ' || p.name || chr(10) || v.url
                from applications a join vacancies v on v.id=a.vacancy_id join profiles p on p.id=a.profile_id
                where a.id=? and p.id=? and p.email<>'' and v.source<>'DEMO'
                and (select count(*) from mail_outbox m where lower(m.recipient)=lower(p.email)
                     and m.queued_at > now()-interval '1 hour') < 12
                and (select count(*) from mail_outbox m join applications prior on prior.id=m.application_id
                     join profiles owner_profile on owner_profile.id=prior.profile_id
                     where owner_profile.owner_id=p.owner_id and m.queued_at > now()-interval '24 hours') < 24
                on conflict(application_id) do nothing
                """, application, profile);
    }

    private void requireProfile(long id, Authentication auth) {
        require(accounts.canAccessProfile(Accounts.identity(auth), id));
    }

    static void require(boolean exists) {
        if (!exists) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Elemento no encontrado.");
    }
}
