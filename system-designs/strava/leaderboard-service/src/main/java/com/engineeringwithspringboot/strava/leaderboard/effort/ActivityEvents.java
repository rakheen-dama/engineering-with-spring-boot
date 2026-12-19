package com.engineeringwithspringboot.strava.leaderboard.effort;

import com.engineeringwithspringboot.strava.leaderboard.board.BoardUpdates;
import com.engineeringwithspringboot.strava.leaderboard.board.Rebuild;
import com.engineeringwithspringboot.strava.leaderboard.window.Windows;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes activity-service's events, one athlete's in order (they share a partition), each at least once. The position
 * in the topic is committed after the transaction, so a crash in between brings the event again (episode 11b).
 */
@Component
public class ActivityEvents {

    private final Efforts efforts;
    private final BoardUpdates boards;
    private final Windows windows;
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    ActivityEvents(Efforts efforts, BoardUpdates boards, Windows windows, JdbcClient db, TransactionTemplate tx,
                   JsonMapper json) {
        this.efforts = efforts;
        this.boards = boards;
        this.windows = windows;
        this.db = db;
        this.tx = tx;
        this.json = json;
    }

    @KafkaListener(topics = "${leaderboard.topics.activities}")
    void onActivity(String value) {
        apply(json.readValue(value, ActivityEvent.class));
    }

    public void apply(ActivityEvent event) {
        tx.executeWithoutResult(status -> {
            Rebuild.sharedLock(db);
            // One athlete's events at a time. Their partition sees to that, except while it changes hands between two
            // consumers: two totals added up side by side would each miss the other's activity.
            db.sql("SELECT pg_advisory_xact_lock(hashtext(?))").param("athlete|" + event.athleteId())
                    .query((rs, n) -> 0).single();
            var effort = event.effort();
            var before = efforts.find(effort.athleteId(), effort.activityId()).orElse(null);
            efforts.save(effort);
            boards.apply(before, effort);
            windows.applied(efforts.find(effort.athleteId(), effort.activityId()).orElseThrow());
        });
    }
}
