package com.engineeringwithspringboot.scalingwrites.live;

import java.nio.charset.StandardCharsets;
import java.util.TreeMap;
import org.apache.kafka.common.utils.Utils;

/**
 * Assigns viewers to broadcast nodes. Each node sits at 100 points on a ring; a viewer belongs
 * to the first node point at or after their own hash. Adding a node only takes viewers from its
 * neighbours, instead of reshuffling everyone the way {@code hash % nodes} would.
 */
final class ConsistentHashRing {

    private static final int POINTS_PER_NODE = 100;

    private final TreeMap<Integer, Integer> ring = new TreeMap<>();

    ConsistentHashRing(int nodes) {
        for (int node = 0; node < nodes; node++) {
            for (int point = 0; point < POINTS_PER_NODE; point++) ring.put(hash("node-" + node + "#" + point), node);
        }
    }

    int nodeFor(long viewerId) {
        var entry = ring.ceilingEntry(hash("viewer:" + viewerId));
        return (entry != null ? entry : ring.firstEntry()).getValue();
    }

    private static int hash(String key) {
        return Utils.murmur2(key.getBytes(StandardCharsets.UTF_8));
    }
}
