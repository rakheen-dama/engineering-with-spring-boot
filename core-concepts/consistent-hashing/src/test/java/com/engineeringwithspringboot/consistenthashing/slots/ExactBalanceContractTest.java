package com.engineeringwithspringboot.consistenthashing.slots;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.consistenthashing.ConsistentHashingTest;
import com.engineeringwithspringboot.consistenthashing.cache.ShardedCache;
import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.placement.Layout;
import com.engineeringwithspringboot.consistenthashing.placement.Placement;
import com.engineeringwithspringboot.consistenthashing.support.Catalog;
import com.engineeringwithspringboot.consistenthashing.support.Counts;
import com.engineeringwithspringboot.consistenthashing.support.Report;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 3. Requirement: every node holds its fair share of keys to within 5%, with four nodes and again after
 * growing to five. (Episode 1 already checks that the growth moves keys only to the new node.)
 * The price of passing is in {@link Layout#routingEntries()}: what every client must hold and agree on.
 */
@ConsistentHashingTest
abstract class ExactBalanceContractTest {

    static final double TOLERANCE = 0.05;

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
    void everyNodeHoldsItsFairShareBeforeAndAfterGrowing() {
        var placement = placements.get(strategy());
        var four = placement.layout(Catalog.members(4));
        assertFairShares(four);

        nodes.flushAll();
        assertFairShares(placement.resize(four, Catalog.members(5)));
    }

    private void assertFairShares(Layout layout) {
        cache.writeAll(layout, Catalog.entries());
        var keys = Counts.keys(nodes, layout.members());
        double fair = (double) Catalog.KEYS / layout.members().size();
        assertThat(keys)
                .as(Report.line("%s, %d nodes, fair share %,.0f keys (±%.0f%%), routing entries every client holds: %,d; keys per node %s",
                        strategy(), layout.members().size(), fair, TOLERANCE * 100, layout.routingEntries(), keys))
                .allSatisfy((node, count) -> assertThat(Math.abs(count - fair) / fair).isLessThanOrEqualTo(TOLERANCE));
    }
}
