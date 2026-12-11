package com.engineeringwithspringboot.consistenthashing.replication;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.consistenthashing.ConsistentHashingTest;
import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.placement.HashRing;
import com.engineeringwithspringboot.consistenthashing.placement.RingVnodes;
import com.engineeringwithspringboot.consistenthashing.support.CacheNodeContainers;
import com.engineeringwithspringboot.consistenthashing.support.Catalog;
import com.engineeringwithspringboot.consistenthashing.support.Counts;
import com.engineeringwithspringboot.consistenthashing.support.Report;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 5. Five nodes on a ring with 128 points each, two copies of every key. Then node-3 stops answering
 * ({@code docker pause}). Requirements:
 * <ol>
 *   <li>every key can still be read from a surviving copy, and no node is written to while node-3 is gone:
 *   a failure moves no data;</li>
 *   <li>when an empty server replaces node-3 (same name, so the same points on the ring), the repair copies to it
 *   exactly the keys node-3 held, and writes nothing anywhere else.</li>
 * </ol>
 */
@ConsistentHashingTest
abstract class ReplicationContractTest {

    static final int COPIES = 2;
    static final String FAILED = "node-3";
    static final int FAILED_INDEX = 2;
    static final int SPARE_INDEX = 5;  // node-6's server

    @Autowired
    CacheNodes nodes;

    @Autowired
    ReplicatedStore store;

    @Autowired
    CacheNodeContainers containers;

    @Autowired
    Map<String, Replication> options;

    final HashRing ring = HashRing.of(Catalog.members(5), RingVnodes.POINTS_PER_NODE);

    private boolean node3Paused;

    abstract String strategy();

    @BeforeEach
    void emptyNodes() {
        nodes.flushAll();
    }

    /** Only unpauses if the test got as far as pausing: otherwise unpause would throw and hide the test's own failure. */
    @AfterEach
    void restoreNode3() {
        if (node3Paused) containers.unpause(FAILED_INDEX);
        node3Paused = false;
        nodes.replace(FAILED, containers.uri(FAILED_INDEX));
    }

    private void pauseNode3() {
        containers.pause(FAILED_INDEX);
        node3Paused = true;
    }

    @Test
    void aNodeFailureLosesNoKeysAndMovesNoData() {
        var replication = options.get(strategy());
        store.writeAll(ring, replication, COPIES, Catalog.entries());
        long heldByFailed = nodes.redis(FAILED).dbsize();

        nodes.resetStats();
        pauseNode3();
        var survivors = survivors();

        var unreadable = new ArrayList<String>();
        for (var key : Catalog.keys()) {
            if (store.get(ring, replication, COPIES, key) == null) unreadable.add(key);
        }

        assertThat(unreadable)
                .as(Report.line("%s: node-3 (%,d keys) stopped answering; keys no surviving node could return: %,d of %,d, e.g. %s with replicas %s",
                        strategy(), heldByFailed, unreadable.size(), Catalog.KEYS,
                        unreadable.stream().limit(3).toList(),
                        unreadable.stream().limit(3).map(key -> replication.replicas(ring, key, COPIES)).toList()))
                .isEmpty();
        assertThat(Counts.calls(nodes, survivors, "set", "mset", "restore"))
                .as("%s: writes on the survivors while node-3 was down", strategy())
                .allSatisfy((node, writes) -> assertThat(writes).isZero());
    }

    @Test
    void aReplacementReceivesExactlyTheKeysTheDeadNodeHeld() {
        var replication = options.get(strategy());
        store.writeAll(ring, replication, COPIES, Catalog.entries());
        long heldByFailed = nodes.redis(FAILED).dbsize();

        pauseNode3();
        nodes.markDown(FAILED);
        nodes.replace(FAILED, containers.uri(SPARE_INDEX));   // node-6's empty server takes node-3's place
        nodes.redis(FAILED).flushall();
        nodes.resetStats();

        long copied = store.repair(ring, replication, COPIES, FAILED);

        var writes = Counts.calls(nodes, Catalog.members(5), "set", "mset", "restore");
        assertThat(nodes.redis(FAILED).dbsize())
                .as(Report.line("%s: keys node-3 held before it died %,d; keys on its replacement after the repair (%,d copied), writes per node %s",
                        strategy(), heldByFailed, copied, writes))
                .isEqualTo(heldByFailed);
        assertThat(writes)
                .as("%s: only the replacement is written to", strategy())
                .allSatisfy((node, count) -> assertThat(count).isEqualTo(node.equals(FAILED) ? heldByFailed : 0));
    }

    private ArrayList<String> survivors() {
        var survivors = new ArrayList<>(Catalog.members(5));
        survivors.remove(FAILED);
        return survivors;
    }
}
