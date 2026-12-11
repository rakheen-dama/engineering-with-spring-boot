package com.engineeringwithspringboot.consistenthashing.movement;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.consistenthashing.ConsistentHashingTest;
import com.engineeringwithspringboot.consistenthashing.cache.ShardedCache;
import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.placement.Placement;
import com.engineeringwithspringboot.consistenthashing.support.Catalog;
import com.engineeringwithspringboot.consistenthashing.support.Counts;
import com.engineeringwithspringboot.consistenthashing.support.Report;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 1. Requirement: when the membership changes, a key changes owner only if it moves <b>to</b> the node
 * that joined or <b>from</b> the node that left. Nodes that stay never swap keys with each other.
 * <p>
 * Measured by the nodes themselves: after the change every key is read once, cache-aside, and each node's
 * {@code keyspace_misses} counts the keys that are not where the new layout looks for them.
 */
@ConsistentHashingTest
abstract class MovementContractTest {

    @Autowired
    CacheNodes nodes;

    @Autowired
    ShardedCache cache;

    @Autowired
    Map<String, Placement> placements;

    abstract String strategy();

    @BeforeEach
    void emptyNodes() {
        nodes.flushAll();
    }

    @Test
    void growingFourToFiveMovesKeysOnlyToTheNewNode() {
        var placement = placements.get(strategy());
        var before = placement.layout(Catalog.members(4));
        cache.writeAll(before, Catalog.entries());
        nodes.resetStats();

        var after = placement.resize(before, Catalog.members(5));
        long misses = cache.readThrough(after, Catalog.keys(), Catalog::load);

        var missesPerNode = Counts.misses(nodes, Catalog.members(5));
        var onOldNodes = new LinkedHashMap<>(missesPerNode);
        onOldNodes.remove("node-5");
        assertThat(onOldNodes)
                .as(Report.line("%s, 4 -> 5 nodes: %,d of %,d keys missed (%.1f%%), per node %s. Misses on node-1..node-4 are keys "
                        + "that moved between nodes that were already there", strategy(), misses, Catalog.KEYS,
                        100.0 * misses / Catalog.KEYS, missesPerNode))
                .allSatisfy((node, count) -> assertThat(count).isZero());
    }

    @Test
    void losingANodeMovesOnlyItsKeys() {
        var placement = placements.get(strategy());
        var before = placement.layout(Catalog.members(4));
        cache.writeAll(before, Catalog.entries());
        long departedKeys = nodes.redis("node-2").dbsize();
        nodes.resetStats();

        var survivors = new ArrayList<>(Catalog.members(4));
        survivors.remove("node-2");
        var after = placement.resize(before, survivors);
        long misses = cache.readThrough(after, Catalog.keys(), Catalog::load);

        assertThat(misses)
                .as(Report.line("%s, 4 -> 3 nodes (node-2 left, holding %,d keys): %,d of %,d keys missed (%.1f%%), per node %s",
                        strategy(), departedKeys, misses, Catalog.KEYS, 100.0 * misses / Catalog.KEYS,
                        Counts.misses(nodes, survivors)))
                .isEqualTo(departedKeys);
    }
}
