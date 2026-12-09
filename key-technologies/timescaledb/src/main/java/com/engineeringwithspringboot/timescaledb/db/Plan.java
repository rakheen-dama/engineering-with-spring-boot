package com.engineeringwithspringboot.timescaledb.db;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * What {@code EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)} reported for one execution: every node that read a
 * relation, and how many rows it produced and threw away. A hypertable is read through its chunks
 * ({@code _hyper_1_2_chunk}); a columnstore chunk through a {@code ColumnarScan} on the chunk, fed by a scan of its
 * compressed twin ({@code _hyper_1_2_chunk_compressed}), where one row is one batch of up to 1,000 samples.
 *
 * @param scans        the nodes that read a relation, depth first
 * @param sharedBlocks 8 KB pages read from shared buffers or disk, by the whole query
 */
public record Plan(List<Scan> scans, long sharedBlocks) {

    /**
     * One node that read a relation. Postgres reports rows and filtered rows per loop; parallel workers and
     * nested loops make several loops.
     */
    public record Scan(String node, String relation, double rows, double removedByFilter, long loops) {

        long produced() {
            return Math.round(rows * loops);
        }

        long read() {
            return Math.round((rows + removedByFilter) * loops);
        }
    }

    static Plan from(JsonNode explain) {
        var top = explain.get(0).get("Plan");
        var scans = new ArrayList<Scan>();
        walk(top, scans);
        long blocks = top.path("Shared Hit Blocks").asLong() + top.path("Shared Read Blocks").asLong();
        return new Plan(scans, blocks);
    }

    private static void walk(JsonNode node, List<Scan> scans) {
        if (node.has("Relation Name")) {
            var type = node.path("Custom Plan Provider").asString(node.get("Node Type").asString());
            scans.add(new Scan(type, node.get("Relation Name").asString(), node.path("Actual Rows").asDouble(),
                    node.path("Rows Removed by Filter").asDouble(), node.path("Actual Loops").asLong(1)));
        }
        for (var child : node.path("Plans")) walk(child, scans);
    }

    public Set<String> relations() {
        return scans.stream().map(Scan::relation).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Rows the scans of these relations looked at: the ones they returned plus the ones their filters dropped. */
    public long rowsRead(Collection<String> relations) {
        return scans.stream().filter(s -> relations.contains(s.relation())).mapToLong(Scan::read).sum();
    }

    /** Rows the scans of these relations returned. On a compressed chunk, one row is one batch to decompress. */
    public long rowsReturned(Collection<String> relations) {
        return scans.stream().filter(s -> relations.contains(s.relation())).mapToLong(Scan::produced).sum();
    }

    @Override
    public String toString() {
        return scans.stream()
                .map(s -> "%s on %s: %d returned, %d read".formatted(s.node(), s.relation(), s.produced(), s.read()))
                .collect(Collectors.joining("; ", "[", "]")) + ", " + sharedBlocks + " buffers";
    }
}
