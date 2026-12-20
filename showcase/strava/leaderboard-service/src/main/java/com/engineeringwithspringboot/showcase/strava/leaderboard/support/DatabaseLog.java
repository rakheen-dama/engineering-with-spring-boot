package com.engineeringwithspringboot.showcase.strava.leaderboard.support;

import org.slf4j.LoggerFactory;
import org.springframework.core.NestedRuntimeException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Says once that Postgres is away and once that it is back. It looks for itself too: hours can pass between two events. */
@Component
public class DatabaseLog {

    private final OutageLog log = new OutageLog(LoggerFactory.getLogger(DatabaseLog.class), "Postgres");
    private final JdbcClient db;

    DatabaseLog(JdbcClient db) {
        this.db = db;
    }

    public void failed(Throwable why) {
        log.failed(why);
    }

    public void answered() {
        log.answered();
    }

    @Scheduled(fixedDelay = 5_000)
    void look() {
        try {
            db.sql("SELECT 1").query(Integer.class).single();
            answered();
        } catch (NestedRuntimeException e) {
            failed(e);
        }
    }
}
