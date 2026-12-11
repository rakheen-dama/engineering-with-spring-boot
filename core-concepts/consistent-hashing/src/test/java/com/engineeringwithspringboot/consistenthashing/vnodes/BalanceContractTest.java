package com.engineeringwithspringboot.consistenthashing.vnodes;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.consistenthashing.ConsistentHashingTest;
import com.engineeringwithspringboot.consistenthashing.cache.ShardedCache;
import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.placement.Placement;
import com.engineeringwithspringboot.consistenthashing.support.Catalog;
import com.engineeringwithspringboot.consistenthashing.support.Counts;
import com.engineeringwithspringboot.consistenthashing.support.Report;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 2. Requirements, with five nodes:
 * <ol>
 *   <li>the busiest node holds at most 1.25 times the mean number of keys ({@code DBSIZE});</li>
 *   <li>when a node leaves, its keys spread out: no survivor takes more than half of them, and at least three of
 *   the four survivors take some (each survivor's {@code keyspace_misses} when every key is read again).</li>
 * </ol>
 */
@ConsistentHashingTest
abstract class BalanceContractTest {

    static final double MAX_OVER_MEAN = 1.25;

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
    void busiestNodeHoldsAtMostAQuarterMoreThanTheMean() {
        var members = Catalog.members(5);
        cache.writeAll(placements.get(strategy()).layout(members), Catalog.entries());

        var keys = Counts.keys(nodes, members);
        double mean = (double) Catalog.KEYS / members.size();
        assertThat(Counts.max(keys) / mean)
                .as(Report.line("%s, keys per node %s: busiest / mean %.2f".formatted(strategy(), keys, Counts.max(keys) / mean)))
                .isLessThanOrEqualTo(MAX_OVER_MEAN);
    }

    @Test
    void aLeavingNodesKeysSpreadOverTheSurvivors() {
        var placement = placements.get(strategy());
        var before = placement.layout(Catalog.members(5));
        cache.writeAll(before, Catalog.entries());
        long departed = nodes.redis("node-3").dbsize();
        nodes.resetStats();

        var survivors = new ArrayList<>(Catalog.members(5));
        survivors.remove("node-3");
        cache.readThrough(placement.resize(before, survivors), Catalog.keys(), Catalog::load);

        var taken = Counts.misses(nodes, survivors);
        var description = Report.line("%s, node-3 left with %,d keys; each survivor took %s".formatted(strategy(), departed, taken));
        assertThat(Counts.total(taken)).as(description).isEqualTo(departed);
        assertThat(Counts.max(taken)).as(description + ": the most any one survivor took").isLessThanOrEqualTo(departed / 2);
        assertThat(taken.values().stream().filter(count -> count > 0).count())
                .as(description + ": survivors that took any").isGreaterThanOrEqualTo(3);
    }
}
