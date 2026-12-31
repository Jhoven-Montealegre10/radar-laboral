package com.radar;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/profiles/{id}/agent")
class AgentApi {
    record Settings(boolean available, boolean enabled, String fullName, String email, String filename,
                    boolean mailboxConnected, Integer accountLimit) {}

    private final JdbcTemplate db;
    private final AgentChannels channels;
    private final boolean demo;

    AgentApi(JdbcTemplate db, AgentChannels channels, @Value("${app.demo}") boolean demo) {
        this.db = db;
        this.channels = channels;
        this.demo = demo;
    }

    @GetMapping
    Settings settings(@PathVariable long id, Authentication auth) {
        var user = own(id, auth);
        var profiles = db.queryForList("""
                select p.email,s.full_name,s.contact_email,s.filename,s.consent_max_account
                from profiles p left join agent_profiles s on s.profile_id=p.id where p.id=?
                """, id);
        var row = profiles.getFirst();
        boolean enabled = row.get("filename") != null;
        String email = (String) (enabled ? row.get("contact_email") : row.get("email"));
        return new Settings(channels.available(), enabled, enabled ? (String) row.get("full_name") : "",
                email, enabled ? (String) row.get("filename") : "", channels.hasMailbox(user.getUsername(), email), (Integer) row.get("consent_max_account"));
    }

    @PostMapping(consumes="multipart/form-data")
    @org.springframework.transaction.annotation.Transactional
    void enable(@PathVariable long id, @RequestParam String fullName, @RequestParam String email,
                @RequestParam boolean consent, @RequestParam MultipartFile file, Authentication auth) throws IOException {
        var user = own(id, auth);
        if (demo || !channels.available()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "El agente todavía requiere configuración.");
        }
        if (!consent || fullName.isBlank() || fullName.length() > 120 || fullName.codePoints().anyMatch(Character::isISOControl)
                || email.length() > 254 || !AgentChannels.validAddress(email)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Revisa el nombre, el correo y la autorización.");
        }
        if (!channels.hasMailbox(user.getUsername(), email)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Usa el correo autorizado para tu cuenta.");
        }
        var analysis = Resume.analyze(file);
        String filename = Resume.filename(file).replaceAll("[\\p{Cntrl}]", "_");
        byte[] resume = file.getBytes();
        db.update("update profiles set cv_name=?,skills=? where id=?",
                filename, String.join(", ", analysis.skills()), id);
        db.update("""
                insert into agent_profiles(profile_id,full_name,contact_email,filename,resume,consent_max_account,consent_max_profile) values (?,?,?,?,?,?,?)
                on conflict(profile_id) do update set full_name=excluded.full_name,
                    contact_email=excluded.contact_email,filename=excluded.filename,resume=excluded.resume,consent_max_account=excluded.consent_max_account, consent_max_profile=excluded.consent_max_profile
                """, id, fullName.strip(), email, filename, resume, ApplicationAgent.MAX_ATTEMPTS_PER_ACCOUNT, ApplicationAgent.MAX_ATTEMPTS_PER_ACCOUNT);
    }

    @DeleteMapping
    void disable(@PathVariable long id, Authentication auth) {
        own(id, auth);
        db.update("delete from agent_profiles where profile_id=?", id);
    }

    @GetMapping("/attempts")
    List<Map<String, Object>> attempts(@PathVariable long id, Authentication auth,
            @RequestParam(defaultValue=PageWindow.DEFAULT) int limit, @RequestParam(defaultValue="0") int offset) {
        own(id, auth);
        var page = new PageWindow(limit, offset);
        return db.queryForList("""
                select t.id,t.channel,t.status,t.started_at,v.title,v.company
                from agent_attempts t join vacancies v on v.id=t.vacancy_id
                where t.profile_id=? order by t.id desc limit ? offset ?
                """, id, page.limit(), page.offset());
    }

    private Accounts.Identity own(long id, Authentication auth) {
        var user = Accounts.identity(auth);
        WorkspaceApi.require(Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from profiles where id=? and owner_id=?)
                """, Boolean.class, id, user.id)));
        return user;
    }
}
