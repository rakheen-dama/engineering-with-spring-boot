package com.engineeringwithspringboot.vectordatabases.db;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * What {@code EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)} reported for one execution: every node that read a relation
 * (and through which index), and how many 8 KB pages the whole query touched.
 *
 * @param scans        the nodes that read a relation, depth first
 * @param sharedBlocks pages read from shared buffers or disk by the whole query
 */
public record Plan(List<Scan> scans, long sharedBlocks) {

    /**
     * One node that read a relation. {@code index} is null for a sequential scan. Postgres reports rows per loop.
     *
     * @param removedByFilter rows the node looked at and dropped: for an HNSW scan with a {@code WHERE}, the
     *                        neighbours it found that did not match
     */
    public record Scan(String node, String relation, String index, long rows, long removedByFilter) {
    }

    static Plan from(JsonNode explain) {
        var top = explain.get(0).get("Plan");
        var scans = new ArrayList<Scan>();
        walk(top, scans);
        long blocks = top.path("Shared Hit Blocks").asLong() + top.path("Shared Read Blocks").asLong();
        return new Plan(scans, blocks);
    }

    private static void walk(JsonNode node, List<Scan> scans) {
        if (node.has("Relation Name") || node.has("Index Name")) {
            long loops = node.path("Actual Loops").asLong(1);
            scans.add(new Scan(node.get("Node Type").asString(), node.path("Relation Name").asString(null),
                    node.path("Index Name").asString(null),
                    Math.round(node.path("Actual Rows").asDouble() * loops),
                    Math.round(node.path("Rows Removed by Filter").asDouble() * loops)));
        }
        for (var child : node.path("Plans")) walk(child, scans);
    }

    /** Indexes any node of the plan read. */
    public Set<String> indexes() {
        return scans.stream().map(Scan::index).filter(i -> i != null)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Whether the plan read the whole of this table, row by row. */
    public boolean seqScans(String relation) {
        return scans.stream().anyMatch(s -> s.node().endsWith("Seq Scan") && relation.equals(s.relation()));
    }

    public long removedByFilter() {
        return scans.stream().mapToLong(Scan::removedByFilter).sum();
    }

    @Override
    public String toString() {
        return scans.stream()
                .map(s -> "%s on %s%s: %d rows, %d removed by filter".formatted(s.node(), s.relation(),
                        s.index() == null ? "" : " using " + s.index(), s.rows(), s.removedByFilter()))
                .collect(Collectors.joining("; ", "[", "]")) + ", " + sharedBlocks + " buffers";
    }
}
