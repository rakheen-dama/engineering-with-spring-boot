package com.engineeringwithspringboot.strava.leaderboard.read;

import com.engineeringwithspringboot.strava.leaderboard.board.Entry;
import jakarta.annotation.PostConstruct;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 11's second ❌ option: a job adds everything up once a night, and readers read its table. Cheap to read, and
 * this morning's run isn't in it until tomorrow.
 */
public class NightlyTotals implements Totals {

    private final JdbcClient db;
    private final TransactionTemplate tx;

    public NightlyTotals(JdbcClient db, TransactionTemplate tx) {
        this.db = db;
        this.tx = tx;
    }

    @PostConstruct
    @Scheduled(cron = "${leaderboard.nightly-cron}")
    public void run() {
        tx.executeWithoutResult(status -> {
            db.sql("DELETE FROM nightly_totals").update();
            db.sql("""
                    INSERT INTO nightly_totals (type, region, athlete_id, metres)
                    SELECT type, coalesce(country, 'world'), athlete_id, sum(metres) FROM efforts WHERE counts
                    GROUP BY GROUPING SETS ((type, country, athlete_id), (type, athlete_id))""").update();
        });
    }

    @Override
    public List<Entry> top(String type, String region, int k) {
        return db.sql("""
                SELECT athlete_id, metres FROM nightly_totals WHERE type = ? AND region = ?
                ORDER BY metres DESC, athlete_id COLLATE "C" DESC LIMIT ?""")
                .params(type, region, k).query(Entry.class).list();
    }
}
