package com.engineeringwithspringboot.showcase.uber.ride.fares;

import com.engineeringwithspringboot.showcase.uber.ride.support.DatabaseLog;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Prices that bought no ride say where people are and where they want to go: they are deleted a day after they ran out. Several
 * instances may do it at once, each takes rows of its own.
 */
@Component
class OldFares {

    static final int AT_ONCE = 1_000;

    private final JdbcClient db;
    private final DatabaseLog log;

    OldFares(JdbcClient db, DatabaseLog log) {
        this.db = db;
        this.log = log;
    }

    @Scheduled(fixedDelayString = "${ride.jobs.old-fares-every}")
    void sweep() {
        log.round("deleting old prices", () -> {
            int deleted;
            do {
                deleted = db.sql("""
                                DELETE FROM fares WHERE id IN (
                                    SELECT id FROM fares WHERE NOT bought AND expires_at <= (SELECT this_moment()) - interval '1 day'
                                    ORDER BY expires_at LIMIT ? FOR UPDATE SKIP LOCKED)""").param(AT_ONCE).update();
            } while (deleted == AT_ONCE);
        });
    }
}
