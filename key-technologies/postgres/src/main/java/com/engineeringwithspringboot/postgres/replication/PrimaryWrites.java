package com.engineeringwithspringboot.postgres.replication;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The write both episode 9 strategies share. */
@Component
class PrimaryWrites {

    private final JdbcClient primary;

    PrimaryWrites(JdbcClient primary) {
        this.primary = primary;
    }

    /** Upserts the bio (autocommit), then returns where the primary's WAL is: at or past that commit. */
    String updateBio(long userId, String bio) {
        primary.sql("""
                INSERT INTO profiles (user_id, bio) VALUES (?, ?)
                ON CONFLICT (user_id) DO UPDATE SET bio = excluded.bio
                """).params(userId, bio).update();
        return primary.sql("SELECT pg_current_wal_lsn()::text").query(String.class).single();
    }
}
