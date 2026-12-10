package com.engineeringwithspringboot.datamodeling.db;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * What {@code EXPLAIN (ANALYZE, FORMAT JSON)} reported for one execution, flattened depth first.
 * See <a href="https://www.postgresql.org/docs/18/using-explain.html">Using EXPLAIN</a>.
 */
public record Plan(List<Node> nodes, long rows) {

    /** One plan node: its type, the table it read (if any), and the rows it looked at over all its loops. */
    public record Node(String type, String relation, long rowsRead) {
    }

    static Plan from(JsonNode explain) {
        var top = explain.get(0).get("Plan");
        var nodes = new ArrayList<Node>();
        walk(top, nodes);
        return new Plan(nodes, Math.round(top.path("Actual Rows").asDouble()));
    }

    private static void walk(JsonNode node, List<Node> nodes) {
        double loops = Math.max(1, node.path("Actual Loops").asDouble());
        // Rows a scan produced plus rows it read and threw away: what it really looked at. Postgres 18 reports both
        // as an average per loop, with decimals (a parallel scan's workers are loops), so multiply before rounding.
        long read = Math.round((node.path("Actual Rows").asDouble() + node.path("Rows Removed by Filter").asDouble()) * loops);
        nodes.add(new Node(node.get("Node Type").asString(), node.path("Relation Name").asString(null), read));
        for (var child : node.path("Plans")) walk(child, nodes);
    }

    /** Rows every scan of {@code table} read. */
    public long rowsRead(String table) {
        return nodes.stream().filter(n -> table.equals(n.relation())).mapToLong(Node::rowsRead).sum();
    }

    public boolean has(String nodeType) {
        return nodes.stream().anyMatch(n -> n.type().equals(nodeType));
    }

    @Override
    public String toString() {
        return nodes.stream().map(n -> n.type() + (n.relation() == null ? "" : " on " + n.relation())
                + " (" + n.rowsRead() + " rows)").reduce((a, b) -> a + " > " + b).orElse("") + ", " + rows + " out";
    }
}
