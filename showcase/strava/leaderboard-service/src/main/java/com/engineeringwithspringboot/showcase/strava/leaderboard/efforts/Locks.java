package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Advisory locks, held to the end of the transaction. Who waits for more than 10 s (the pool's lock_timeout) tries again later. */
@Component
public class Locks {

    private static final String REBUILD = "hashtext('leaderboard-rebuild')";

    private final JdbcClient db;

    Locks(JdbcClient db) {
        this.db = db;
    }

    /** For the rebuild: no event is being applied. */
    public void everything() {
        take(db.sql("SELECT pg_advisory_xact_lock(" + REBUILD + ")"));
    }

    /**
     * For an event: no rebuild is going on, and nobody else adds up this athlete. Their partition sees to the second, except
     * while it changes hands between two consumers: then each sum would miss what the other one saves.
     */
    void athlete(String athleteId) {
        take(db.sql("SELECT pg_advisory_xact_lock_shared(" + REBUILD + ")"));
        take(db.sql("SELECT pg_advisory_xact_lock(hashtext(?))").param("athlete|" + athleteId));
    }

    private static void take(JdbcClient.StatementSpec lock) {
        lock.query((_, _) -> 0).single();
    }
}
