package com.engineeringwithspringboot.showcase.scalingreads.app;

import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What Postgres did for a statement: {@code EXPLAIN (ANALYZE)}, and how many rows it took from tables and indexes. */
public record Plans(String text, long rowsRead) {

    public static Plans of(JdbcClient jdbc, String sql) {
        var text = jdbc.sql("EXPLAIN (ANALYZE, FORMAT JSON) " + sql).query(String.class).single();
        return new Plans(text, rows(JsonMapper.shared().readTree(text).get(0).get("Plan")));
    }

    private static long rows(JsonNode node) {
        long rows = 0;
        if (node.get("Node Type").asString().contains("Scan") && node.has("Relation Name")) {
            var removed = node.has("Rows Removed by Filter") ? node.get("Rows Removed by Filter").asDouble() : 0;
            rows = Math.round((node.get("Actual Rows").asDouble() + removed) * node.get("Actual Loops").asLong());
        }
        if (node.has("Plans")) {
            for (var child : node.get("Plans")) {
                rows += rows(child);
            }
        }
        return rows;
    }
}
