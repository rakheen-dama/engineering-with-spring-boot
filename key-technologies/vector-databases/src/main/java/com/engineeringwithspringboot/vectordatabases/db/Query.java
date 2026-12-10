package com.engineeringwithspringboot.vectordatabases.db;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One SQL statement, its parameters and the settings it runs under ({@code SET LOCAL hnsw.ef_search = 100}).
 * Every search strategy is one of these: the app runs it, and a test (or a {@code /plan} endpoint) asks Postgres
 * how it ran it.
 */
public record Query(String sql, List<Object> params, Map<String, String> settings) {

    public static Query of(String sql, Object... params) {
        return new Query(sql, List.of(params), Map.of());
    }

    /** The same query under {@code SET LOCAL name = value}, for this transaction only. */
    public Query with(String name, String value) {
        var more = new LinkedHashMap<>(settings);
        more.put(name, value);
        return new Query(sql, params, Map.copyOf(more));
    }
}
