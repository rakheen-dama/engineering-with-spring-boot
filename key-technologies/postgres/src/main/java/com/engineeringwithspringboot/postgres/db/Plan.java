package com.engineeringwithspringboot.postgres.db;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * What {@code EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)} reported for one execution: the plan tree, as
 * Postgres ran it. See <a href="https://www.postgresql.org/docs/18/using-explain.html">Using EXPLAIN</a>.
 *
 * @param nodes        every plan node, depth first, e.g. {@code [Limit, Index Scan]}
 * @param relations    the tables (or partitions) the plan read
 * @param indexes      the indexes the plan read
 * @param sharedBlocks 8 KB pages read from shared buffers or disk, by the whole query
 * @param heapFetches  rows an Index Only Scan still had to look up in the table
 * @param rows         rows the top node returned
 */
public record Plan(List<String> nodes, Set<String> relations, Set<String> indexes,
                   long sharedBlocks, long heapFetches, long rows) {

    static Plan from(JsonNode explain) {
        var top = explain.get(0).get("Plan");
        var nodes = new ArrayList<String>();
        var relations = new LinkedHashSet<String>();
        var indexes = new LinkedHashSet<String>();
        long[] heapFetches = {0};
        walk(top, nodes, relations, indexes, heapFetches);
        long blocks = top.path("Shared Hit Blocks").asLong() + top.path("Shared Read Blocks").asLong();
        return new Plan(nodes, relations, indexes, blocks, heapFetches[0], top.path("Actual Rows").asLong());
    }

    private static void walk(JsonNode node, List<String> nodes, Set<String> relations, Set<String> indexes,
                             long[] heapFetches) {
        nodes.add(node.get("Node Type").asString());
        if (node.has("Relation Name")) relations.add(node.get("Relation Name").asString());
        if (node.has("Index Name")) indexes.add(node.get("Index Name").asString());
        heapFetches[0] += node.path("Heap Fetches").asLong();
        for (var child : node.path("Plans")) walk(child, nodes, relations, indexes, heapFetches);
    }

    public boolean has(String nodeType) {
        return nodes.contains(nodeType);
    }

    @Override
    public String toString() {
        return "%s on %s via %s: %d rows, %d buffers, %d heap fetches"
                .formatted(String.join(" > ", nodes), relations, indexes, rows, sharedBlocks, heapFetches);
    }
}
