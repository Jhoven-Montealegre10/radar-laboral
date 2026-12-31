package com.radar;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class ApplicationAgent {
    private static final Logger LOG = LoggerFactory.getLogger(ApplicationAgent.class);
    static final int MAX_ATTEMPTS_PER_ACCOUNT = 20;
    private static final int MAX_ATTEMPTS_PER_RUN = 6;

    record Candidate(long owner, long profile, long vacancy, String username, String email, String url) {}

    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final AgentChannels channels;
    private final WorkspaceApi workspace;
    private final SearchFilters filters;

    ApplicationAgent(JdbcTemplate db, TransactionTemplate transactions, AgentChannels channels, WorkspaceApi workspace, SearchFilters filters) {
        this.db = db;
        this.transactions = transactions;
        this.channels = channels;
        this.workspace = workspace;
        this.filters = filters;
    }

    @Scheduled(initialDelay = 15000, fixedDelay = 60000)
    void run() {
        if (!channels.available()) return;
        db.update("""
                update agent_attempts set status='REVIEW',finished_at=now()
                where status='SENDING' and started_at<now()-interval '15 minutes'
                """);
        var candidates = db.query("""
                select p.owner_id,r.profile_id,r.vacancy_id,a.username,s.contact_email,v.url
                from daily_recommendations r join agent_profiles s on s.profile_id=r.profile_id
                join profiles p on p.id=r.profile_id join accounts a on a.id=p.owner_id
                join vacancies v on v.id=r.vacancy_id
                where a.enabled and v.active and not v.hidden and v.owner_id is null and v.source<>'DEMO'
                  and r.reviewed_on >= (now() at time zone 'UTC')::date - 1
                  and not exists(select 1 from agent_attempts t where t.owner_id=p.owner_id and t.vacancy_id=v.id)
                order by r.priority,(select count(*) from agent_attempts recent where recent.profile_id=p.id
                    and recent.started_at>=now()-interval '24 hours'),r.score desc,r.profile_id,r.vacancy_id
                """, (rs, row) -> new Candidate(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                rs.getString(4), rs.getString(5), rs.getString(6)));
        int processed = 0;
        for (var candidate : candidates) {
            var destination = channels.destination(candidate.url());
            if (!channels.eligible(destination, candidate.username(), candidate.email())
                    || !filters.eligible(candidate.profile(), candidate.vacancy())) continue;
            var submission = claim(candidate, destination.channel());
            if (submission == null) continue;
            deliver(candidate, destination, submission);
            if (++processed >= MAX_ATTEMPTS_PER_RUN) break;
        }
    }

    private AgentChannels.Submission claim(Candidate candidate, AgentChannels.Channel channel) {
        return transactions.execute(transaction -> {
            db.execute("select pg_advisory_xact_lock(649810127)");
            List<Long> ids = db.queryForList("""
                    insert into agent_attempts(owner_id,profile_id,vacancy_id,channel,status)
                    select p.owner_id,p.id,v.id,?,'SENDING'
                    from profiles p join accounts a on a.id=p.owner_id join agent_profiles s on s.profile_id=p.id
                    join vacancies v on v.id=? join daily_recommendations r on r.profile_id=p.id and r.vacancy_id=v.id
                    where p.id=? and p.owner_id=? and a.enabled and s.contact_email=? and v.url=?
                      and v.owner_id is null and v.active and not v.hidden and v.source<>'DEMO'
                      and not exists(select 1 from applications ap join profiles pp on pp.id=ap.profile_id
                          where pp.owner_id=p.owner_id and ap.vacancy_id=v.id and ap.status<>'SAVED')
                      and (select count(*) from agent_attempts t where t.owner_id=p.owner_id
                          and t.started_at>=now()-interval '24 hours') < least(?,s.consent_max_account)
                      and (select count(*) from agent_attempts t where t.profile_id=p.id
                          and t.started_at>=now()-interval '24 hours') < s.consent_max_profile
                    on conflict(owner_id,vacancy_id) do nothing returning id
                    """, Long.class, channel.name(), candidate.vacancy(), candidate.profile(), candidate.owner(),
                    candidate.email(), candidate.url(), MAX_ATTEMPTS_PER_ACCOUNT);
            if (ids.isEmpty()) return null;
            return db.query("""
                    select s.full_name,s.contact_email,s.filename,s.resume,v.title,v.company,v.description,p.skills
                    from agent_profiles s join profiles p on p.id=s.profile_id cross join vacancies v
                    where s.profile_id=? and v.id=? and s.contact_email=?
                    """, (rs, row) -> new AgentChannels.Submission(ids.getFirst(), rs.getString(1),
                    rs.getString(2), rs.getString(3), rs.getBytes(4), rs.getString(5), rs.getString(6),
                    rs.getString(7), rs.getString(8)), candidate.profile(), candidate.vacancy(), candidate.email())
                    .stream().findFirst().orElseGet(() -> {
                        transition(ids.getFirst(), "FAILED");
                        return null;
                    });
        });
    }

    private void deliver(Candidate candidate, AgentChannels.Destination destination, AgentChannels.Submission job) {
        String draft;
        try {
            draft = channels.draft(job);
        } catch (Exception exception) {
            LOG.warn("Falló la redacción del intento {} ({})", job.id(), exception.getClass().getSimpleName());
            transition(job.id(), "FAILED");
            return;
        }
        if (!filters.eligible(candidate.profile(), candidate.vacancy()) || !Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from agent_profiles s join profiles p on p.id=s.profile_id
                    join accounts a on a.id=p.owner_id cross join vacancies v
                    where s.profile_id=? and s.contact_email=? and s.resume=? and a.enabled and v.id=?
                      and v.url=? and v.active and not v.hidden
                      and not exists(select 1 from applications ap join profiles pp on pp.id=ap.profile_id
                          where pp.owner_id=p.owner_id and ap.vacancy_id=v.id and ap.status<>'SAVED'))
                """, Boolean.class, candidate.profile(), job.email(), job.resume(), candidate.vacancy(), candidate.url()))) {
            transition(job.id(), "FAILED");
            return;
        }
        try {
            channels.submit(destination, candidate.username(), job, draft);
            transactions.executeWithoutResult(transaction -> confirm(candidate, job));
        } catch (Exception exception) {
            LOG.warn("El intento {} requiere verificar la entrega ({})", job.id(), exception.getClass().getSimpleName());
            transition(job.id(), "REVIEW");
        }
    }

    private void confirm(Candidate candidate, AgentChannels.Submission job) {
        if (transition(job.id(), "CONFIRMED") == 0) return;
        var ids = db.queryForList("""
                insert into applications(profile_id,vacancy_id,status,notes)
                values (?,?,'SENT','Envío confirmado por el canal del agente.')
                on conflict(profile_id,vacancy_id) do update set status='SENT',updated_at=now()
                where applications.status='SAVED' returning id
                """, Long.class, candidate.profile(), candidate.vacancy());
        long applicationId;
        if (ids.isEmpty()) {
            applicationId = db.queryForObject("select id from applications where profile_id=? and vacancy_id=?",
                    Long.class, candidate.profile(), candidate.vacancy());
        } else {
            applicationId = ids.getFirst();
            workspace.recordHistory(applicationId);
        }
        db.update("""
                insert into mail_outbox(application_id,recipient,body) values (?,?,?)
                on conflict(application_id) do nothing
                """, applicationId, job.email(), "Envío confirmado por el canal de postulación.\nEmpresa: " + job.company()
                + "\nCargo: " + job.title() + "\nDescripción: "
                + job.description().substring(0, Math.min(4000, job.description().length())) + "\n" + candidate.url());
    }

    private int transition(long id, String status) {
        return db.update("update agent_attempts set status=?,finished_at=now() where id=? and status='SENDING'", status, id);
    }
}
