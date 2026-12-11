package com.engineeringwithspringboot.consistenthashing.replication;

import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.placement.HashRing;
import io.lettuce.core.RedisException;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanCursor;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Keys stored on several nodes, chosen by a {@link Replication}. A read tries the copies in order and skips a node
 * that is down; a node that fails a command is marked down. A failure moves no data: reads just use another copy.
 * Data moves only when a replacement joins, in {@link #repair}.
 */
@Component
public class ReplicatedStore {

    private static final int BATCH = 1_000;

    private final CacheNodes nodes;

    public ReplicatedStore(CacheNodes nodes) {
        this.nodes = nodes;
    }

    /** Writes every entry to each of its replicas (a node named twice holds the key once). */
    public void writeAll(HashRing ring, Replication replication, int copies, Map<String, String> entries) {
        var perNode = new HashMap<String, Map<String, String>>();
        entries.forEach((key, value) -> {
            for (var node : new LinkedHashSet<>(replication.replicas(ring, key, copies))) {
                perNode.computeIfAbsent(node, n -> new HashMap<>()).put(key, value);
            }
        });
        perNode.forEach((node, values) -> {
            var batch = new HashMap<String, String>();
            for (var entry : values.entrySet()) {
                batch.put(entry.getKey(), entry.getValue());
                if (batch.size() == BATCH) {
                    nodes.redis(node).mset(batch);
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) nodes.redis(node).mset(batch);
        });
    }

    /** The value from the first live copy that has it, or {@code null} if no live node does. */
    public String get(HashRing ring, Replication replication, int copies, String key) {
        for (var node : replication.replicas(ring, key, copies)) {
            if (nodes.isDown(node)) continue;
            try {
                var value = nodes.redis(node).get(key);
                if (value != null) return value;
            } catch (RedisException e) {
                nodes.markDown(node);
            }
        }
        return null;
    }

    /**
     * A new, empty server has taken a dead node's name (and so its points on the ring). Every key whose replicas
     * include it is copied to it once ({@code DUMP} from the first live copy, {@code RESTORE} on the replacement).
     * Returns the number of keys copied.
     */
    public long repair(HashRing ring, Replication replication, int copies, String replacement) {
        var restored = new HashSet<String>();  // SCAN may return a key more than once
        for (var source : ring.members()) {
            if (source.equals(replacement) || nodes.isDown(source)) continue;
            var redis = nodes.redis(source);
            var cursor = ScanCursor.INITIAL;
            do {
                var scan = redis.scan(cursor, ScanArgs.Builder.limit(BATCH));
                for (var key : scan.getKeys()) {
                    List<String> replicas = replication.replicas(ring, key, copies);
                    if (!replicas.contains(replacement) || !source.equals(firstLiveCopy(replicas, replacement))) continue;
                    if (restored.add(key)) nodes.redis(replacement).restore(key, 0, redis.dump(key));
                }
                cursor = scan;
            } while (!cursor.isFinished());
        }
        return restored.size();
    }

    private String firstLiveCopy(List<String> replicas, String replacement) {
        return replicas.stream().filter(node -> !node.equals(replacement) && !nodes.isDown(node)).findFirst().orElse(null);
    }
}
