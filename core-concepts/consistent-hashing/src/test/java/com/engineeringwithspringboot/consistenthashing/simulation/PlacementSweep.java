package com.engineeringwithspringboot.consistenthashing.simulation;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.consistenthashing.placement.HashRing;
import com.engineeringwithspringboot.consistenthashing.placement.Layout;
import com.engineeringwithspringboot.consistenthashing.placement.Modulo;
import com.engineeringwithspringboot.consistenthashing.placement.Placement;
import com.engineeringwithspringboot.consistenthashing.placement.Ring;
import com.engineeringwithspringboot.consistenthashing.placement.RingVnodes;
import com.engineeringwithspringboot.consistenthashing.placement.Slots;
import com.engineeringwithspringboot.consistenthashing.support.Catalog;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The placements without Redis: 200,000 keys routed in memory, swept over cluster size and points per node.
 * Prints Markdown tables for the README, each with the prediction next to the measurement. The assertions only
 * check the shape (which option moves more, that more points means less spread), never exact values.
 * <pre>./gradlew :core-concepts:consistent-hashing:simulate</pre>
 */
@Tag("simulation")
class PlacementSweep {

    static final int KEYS = 200_000;
    static final int CLUSTERS = 100;
    static final List<String> SEQUENTIAL = IntStream.range(0, KEYS).mapToObj(i -> "product:" + i).toList();
    static final List<String> RANDOM = randomKeys();

    static final Map<String, Placement> PLACEMENTS = new LinkedHashMap<>();

    static {
        PLACEMENTS.put("modulo", new Modulo());
        PLACEMENTS.put("ring", new Ring());
        PLACEMENTS.put("ring-vnodes", new RingVnodes());
        PLACEMENTS.put("slots", new Slots());
    }

    @Test
    void keysMovedWhenGrowingByOneNode() {
        System.out.printf("%n### Keys moved when N grows to N + 1 (%,d keys)%n%n", KEYS);
        System.out.println("| N → N+1 | modulo | predicted N/(N+1) | ring | ring-vnodes | slots | predicted 1/(N+1) |");
        System.out.println("|---|---|---|---|---|---|---|");
        for (int n : new int[] {2, 3, 4, 8, 16}) {
            var moved = new HashMap<String, Double>();
            PLACEMENTS.forEach((name, placement) -> {
                var before = placement.layout(Catalog.members(n));
                moved.put(name, movedFraction(before, placement.resize(before, Catalog.members(n + 1)), SEQUENTIAL));
            });
            System.out.printf("| %d → %d | %s | %s | %s | %s | %s | %s |%n", n, n + 1, pct(moved.get("modulo")),
                    pct((double) n / (n + 1)), pct(moved.get("ring")), pct(moved.get("ring-vnodes")),
                    pct(moved.get("slots")), pct(1.0 / (n + 1)));
            assertThat(moved.get("modulo")).isGreaterThan(moved.get("ring-vnodes"));
            assertThat(moved.get("modulo")).isGreaterThan(moved.get("slots"));
        }
    }

    /**
     * A node's share of the ring is the sum of the arcs ending at its points. With N nodes of v points each placed at
     * random, that sum follows a Beta(v, (N - 1) v) distribution, whose coefficient of variation is
     * sqrt((N - 1) / (N v + 1)): the prediction column. Five nodes are too few to estimate a spread from, so the
     * spread columns average 100 clusters (different node names, exact arc lengths); the first column is this
     * module's own cluster, node-1..node-5, counted on keys.
     */
    @Test
    void balanceAgainstPointsPerNode() {
        int n = 5;
        System.out.printf("%n### Balance with %d nodes against points per node%n%n", n);
        System.out.println("| points per node | node-1..5, busiest / mean (200,000 keys) | 100 clusters: mean busiest / mean | 100 clusters: mean spread (CV) | predicted spread √((N−1)/(N·v+1)) |");
        System.out.println("|---|---|---|---|---|");
        double previous = Double.MAX_VALUE;
        for (int points : new int[] {1, 4, 16, 64, 128, 256, 1024}) {
            double ours = maxOverMean(shares(HashRing.of(Catalog.members(n), points), SEQUENTIAL));
            double cv = 0, busiest = 0;
            for (int cluster = 0; cluster < CLUSTERS; cluster++) {
                int c = cluster;
                var shares = HashRing.of(IntStream.rangeClosed(1, n).mapToObj(i -> "c" + c + "-node-" + i).toList(), points).arcShares();
                cv += coefficientOfVariation(shares.values());
                busiest += shares.values().stream().mapToDouble(Double::doubleValue).max().orElseThrow() * n;
            }
            cv /= CLUSTERS;
            busiest /= CLUSTERS;
            System.out.printf("| %,d | %.2f | %.2f | %s | %s |%n", points, ours, busiest, pct(cv),
                    pct(Math.sqrt((n - 1.0) / (n * points + 1.0))));
            assertThat(cv).isLessThan(previous);
            previous = cv;
        }
        var slots = new Slots().layout(Catalog.members(n));
        for (var keys : List.of(Map.entry("sequential ids", SEQUENTIAL), Map.entry("random UUIDs", RANDOM))) {
            var shares = shares(slots, keys.getValue());
            System.out.printf("| slots (16,384), %s | %.2f | – | %s | – |%n", keys.getKey(), maxOverMean(shares),
                    pct(coefficientOfVariation(shares.values().stream().map(Long::doubleValue).toList())));
        }
    }

    @Test
    void nextPointsPutsBothCopiesOnOneNode() {
        System.out.printf("%n### `next-points`: keys whose two copies land on one node (%,d keys)%n%n", KEYS);
        System.out.println("| nodes | points per node | both copies on one node | predicted (points − 1) / (nodes × points − 1) |");
        System.out.println("|---|---|---|---|");
        for (int n : new int[] {5, 10}) {
            for (int points : new int[] {1, 16, 128, 1024}) {
                var ring = HashRing.of(Catalog.members(n), points);
                long same = SEQUENTIAL.stream().filter(key -> {
                    var copies = ring.nextPoints(key, 2);
                    return copies.get(0).equals(copies.get(1));
                }).count();
                double predicted = (points - 1.0) / (n * points - 1.0);
                System.out.printf("| %d | %,d | %s | %s |%n", n, points, pct((double) same / KEYS), pct(predicted));
                if (points == 1) assertThat(same).isZero();
                else assertThat(same).isPositive();
            }
        }
    }

    @Test
    void routingState() {
        var members = Catalog.members(5);
        System.out.println("\n### What every client must hold and agree on, 5 nodes\n");
        System.out.println("| option | routing entries | derived locally |");
        System.out.println("|---|---|---|");
        PLACEMENTS.forEach((name, placement) -> {
            var layout = placement.layout(members);
            var derived = layout instanceof HashRing ring ? "%,d ring points from the names".formatted(ring.pointsPerNode() * members.size()) : "–";
            System.out.printf("| %s | %,d | %s |%n", name, layout.routingEntries(), derived);
        });
        assertThat(new Slots().layout(members).routingEntries()).isEqualTo(16_384);
    }

    private static double movedFraction(Layout before, Layout after, List<String> keys) {
        return (double) keys.stream().filter(key -> !before.owner(key).equals(after.owner(key))).count() / keys.size();
    }

    private static Map<String, Long> shares(Layout layout, List<String> keys) {
        var counts = new HashMap<String, Long>();
        layout.members().forEach(node -> counts.put(node, 0L));
        for (var key : keys) counts.merge(layout.owner(key), 1L, Long::sum);
        return counts;
    }

    private static double maxOverMean(Map<String, Long> shares) {
        double mean = shares.values().stream().mapToLong(Long::longValue).average().orElseThrow();
        return shares.values().stream().mapToLong(Long::longValue).max().orElseThrow() / mean;
    }

    private static double coefficientOfVariation(Collection<Double> values) {
        double mean = values.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
        double variance = values.stream().mapToDouble(v -> (v - mean) * (v - mean)).average().orElseThrow();
        return Math.sqrt(variance) / mean;
    }

    private static String pct(double fraction) {
        return "%.1f%%".formatted(100 * fraction);
    }

    private static List<String> randomKeys() {
        var random = new Random(42);
        return IntStream.range(0, KEYS).mapToObj(i -> new UUID(random.nextLong(), random.nextLong()).toString()).toList();
    }
}
