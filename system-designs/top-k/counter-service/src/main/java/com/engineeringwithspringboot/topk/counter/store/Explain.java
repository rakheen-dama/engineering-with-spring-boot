package com.engineeringwithspringboot.topk.counter.store;

import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs a query under {@code EXPLAIN (ANALYZE, FORMAT JSON)} and adds up what its scans read: the rows each scan
 * returned plus the rows its filters dropped, over all its loops. Bitmap index scans are left out: their rows are
 * the heap scan's, counted there. Timescale's ChunkAppend is a custom node over the chunks' own scans.
 */
final class Explain {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Explain() {
    }

    static Counts.Explained of(int shard, JdbcClient db, Query query) {
        var json = db.sql("EXPLAIN (ANALYZE, FORMAT JSON) " + query.sql()).params(query.params())
                .query(String.class).single();
        var plan = JSON.readTree(json).get(0).get("Plan");
        return new Counts.Explained(shard, query.sql(), rowsRead(plan), outline(plan));
    }

    /** {@code Limit(10) > Index Only Scan on _hyper_3_6_chunk using ..._top(10)}: each node, with its actual rows. */
    static String outline(JsonNode node) {
        var text = new StringBuilder(node.path("Node Type").asString(""));
        if (node.has("Relation Name")) {
            text.append(" on ").append(node.get("Relation Name").asString());
        }
        if (node.has("Index Name")) {
            text.append(" using ").append(node.get("Index Name").asString());
        }
        text.append('(').append(Math.round(node.path("Actual Rows").asDouble(0))).append(')');
        var children = new java.util.ArrayList<String>();
        for (var child : node.path("Plans")) {
            children.add(outline(child));
        }
        if (!children.isEmpty()) {
            text.append(" > ").append(children.size() == 1 ? children.getFirst() : children.toString());
        }
        return text.toString();
    }

    static long rowsRead(JsonNode node) {
        long rows = 0;
        var type = node.path("Node Type").asString("");
        if (type.endsWith("Scan") && !type.equals("Bitmap Index Scan")) {
            double perLoop = node.path("Actual Rows").asDouble(0) + node.path("Rows Removed by Filter").asDouble(0)
                    + node.path("Rows Removed by Index Recheck").asDouble(0);
            rows += Math.round(perLoop * node.path("Actual Loops").asDouble(1));
        }
        for (var child : node.path("Plans")) {
            rows += rowsRead(child);
        }
        return rows;
    }
}
