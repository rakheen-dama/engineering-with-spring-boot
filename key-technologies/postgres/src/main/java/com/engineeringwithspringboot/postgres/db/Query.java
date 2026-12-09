package com.engineeringwithspringboot.postgres.db;

import java.util.List;

/**
 * One SQL statement and its parameters. The read strategies of episodes 2-5 are each one of these:
 * the app can run it, and a test (or {@code /plan}) can ask Postgres how it runs it.
 */
public record Query(String sql, List<Object> params) {

    public static Query of(String sql, Object... params) {
        return new Query(sql, List.of(params));
    }
}
