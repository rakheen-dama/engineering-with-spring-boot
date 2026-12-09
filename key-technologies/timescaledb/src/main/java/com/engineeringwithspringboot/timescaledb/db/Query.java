package com.engineeringwithspringboot.timescaledb.db;

import java.util.List;

/**
 * One SQL statement and its parameters. The read strategies are each one of these: the app can run it,
 * and a test (or a {@code /plan} endpoint) can ask the database how it runs it.
 */
public record Query(String sql, List<Object> params) {

    public static Query of(String sql, Object... params) {
        return new Query(sql, List.of(params));
    }
}
