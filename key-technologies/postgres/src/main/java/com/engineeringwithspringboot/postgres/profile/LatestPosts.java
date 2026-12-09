package com.engineeringwithspringboot.postgres.profile;

import com.engineeringwithspringboot.postgres.db.Query;

/**
 * Episode 2: the profile page shows a user's 20 newest posts. Each strategy is the same SQL against its
 * own copy of the table; what differs is the index Postgres can use.
 */
public interface LatestPosts {

    int LIMIT = 20;

    /** Returns {@code id, title, created_at}, newest first. */
    Query latest(long userId);

    static Query against(String table, long userId) {
        return Query.of("""
                SELECT id, title, created_at FROM %s
                WHERE user_id = ?
                ORDER BY created_at DESC
                LIMIT %d
                """.formatted(table, LIMIT), userId);
    }
}
