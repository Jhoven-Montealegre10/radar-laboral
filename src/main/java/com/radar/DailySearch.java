package com.radar;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class DailySearch {
    private final JdbcTemplate db;
    private final WorkspaceApi workspace;
    private final TransactionTemplate transactions;
    private final ZoneId zone;
    private final SearchRanking ranking;

    DailySearch(JdbcTemplate db, WorkspaceApi workspace, TransactionTemplate transactions, SearchRanking ranking,
                @Value("${app.daily-zone}") String zone) {
        this.db = db;
        this.workspace = workspace;
        this.transactions = transactions;
        this.ranking = ranking;
        this.zone = ZoneId.of(zone);
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron="${app.daily-cron}", zone="${app.daily-zone}")
    void review() {
        LocalDate today = LocalDate.now(zone);
        var profiles = db.queryForList("""
                select p.id,p.roles,p.skills from profiles p join accounts a on p.owner_id=a.id
                where a.enabled and (p.roles<>'' or p.skills<>'') order by p.id
                """);
        for (var profile : profiles) {
            long id = (long) profile.get("id");
            var tracked = new java.util.HashSet<>(db.queryForList(
                    "select vacancy_id from applications where profile_id=?", Long.class, id));
            var matches = ranking.rank(shortlist(workspace.matchesForProfile(id).stream()
                    .filter(match -> !tracked.contains(match.id())).toList()),
                    (String) profile.get("roles"), (String) profile.get("skills"));
            transactions.executeWithoutResult(transaction -> {
                if (db.queryForList("select id from profiles where id=? for update", Long.class, id).isEmpty()) return;
                db.update("delete from daily_recommendations where profile_id=?", id);
                for (int priority = 0; priority < matches.size(); priority++) {
                    var match = matches.get(priority);
                    db.update("""
                            insert into daily_recommendations(profile_id,vacancy_id,score,reviewed_on,priority)
                            values (?,?,?,?,?)
                            """, id, match.id(), match.score(), today, priority);
                }
            });
        }
    }

    static List<WorkspaceApi.Match> shortlist(List<WorkspaceApi.Match> matches) {
        return matches.stream()
                .filter(match -> match.score() >= 40)
                .filter(match -> match.source().startsWith("GH:") || match.source().equals("DEMO"))
                .limit(15).toList();
    }
}
