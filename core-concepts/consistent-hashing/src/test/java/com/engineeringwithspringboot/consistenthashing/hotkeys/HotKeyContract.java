package com.engineeringwithspringboot.consistenthashing.hotkeys;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.consistenthashing.ConsistentHashingTest;
import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.placement.HashRing;
import com.engineeringwithspringboot.consistenthashing.placement.RingVnodes;
import com.engineeringwithspringboot.consistenthashing.support.Catalog;
import com.engineeringwithspringboot.consistenthashing.support.Counts;
import com.engineeringwithspringboot.consistenthashing.support.Report;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 4. Five nodes, 10,000 requests, 90% of them on one counter ({@code likes:headliner}), the rest spread
 * over 200 others. Requirement: no node handles more commands than 40% of the requests, so work that one request
 * multiplies into several commands counts against the option. Counts come from each node's
 * {@code INFO commandstats} ({@code get} and {@code incr} calls). Every count read back must be exact.
 * <p>
 * Two contracts: {@link HotReadsContractTest}, a read-heavy hot key (the like count on a page everyone opens), and
 * {@link HotWritesContractTest}, a write-heavy one (everyone pressing like). Each option passes at most one.
 */
@ConsistentHashingTest
abstract class HotKeyContract {

    static final String HOT = "likes:headliner";
    static final int REQUESTS = 10_000;
    static final int COLD_COUNTERS = 200;
    static final int SETUP_LIKES = 50;
    static final double MAX_SHARE = 0.40;

    @Autowired
    CacheNodes nodes;

    @Autowired
    Map<String, Counters> options;

    final HashRing ring = HashRing.of(Catalog.members(5), RingVnodes.POINTS_PER_NODE);

    abstract String strategy();

    @BeforeEach
    void emptyNodes() {
        nodes.flushAll();
    }

    void assertBusiestNodeWithinBound(String traffic) {
        var commands = Counts.calls(nodes, ring.members(), "get", "incr");
        assertThat(Counts.max(commands))
                .as(Report.line("%s, %s: %,d requests became %,d commands, per node %s; the busiest node may handle at most %.0f%% of the requests",
                        strategy(), traffic, REQUESTS, Counts.total(commands), commands, MAX_SHARE * 100))
                .isLessThanOrEqualTo((long) (REQUESTS * MAX_SHARE));
    }

    static String cold(int index) {
        return "likes:event-" + index;
    }
}
