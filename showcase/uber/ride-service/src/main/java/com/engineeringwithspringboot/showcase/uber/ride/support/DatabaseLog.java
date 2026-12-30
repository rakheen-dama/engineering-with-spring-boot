package com.engineeringwithspringboot.showcase.uber.ride.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedRuntimeException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Says once that Postgres is away and once that it is back. It looks for itself too: hours can pass between two events. */
@Component
public class DatabaseLog {

    private static final Logger log = LoggerFactory.getLogger(DatabaseLog.class);

    private final OutageLog outages = new OutageLog(log, "Postgres");
    private final JdbcClient db;

    DatabaseLog(JdbcClient db) {
        this.db = db;
    }

    public void failed(Throwable why) {
        outages.failed(why);
    }

    public void answered() {
        outages.answered();
    }

    /** One round of a job. It fails with the database, and the next round comes anyway. */
    public void round(String job, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            if (DatabaseErrors.unavailable(e)) {
                failed(e);
            } else {
                log.warn("{} failed; it is tried again", job, e);
            }
        }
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
