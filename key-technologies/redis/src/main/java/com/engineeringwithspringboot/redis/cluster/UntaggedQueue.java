package com.engineeringwithspringboot.redis.cluster;

import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;
import org.springframework.stereotype.Component;

/**
 * ❌ {@code queue:pending} and {@code queue:inflight}: the slot is CRC16 of the whole key name mod 16,384,
 * so the two keys land in different slots, and Redis refuses the LMOVE with
 * {@code CROSSSLOT Keys in request don't hash to the same slot}. Fine on a single server; broken in a cluster.
 */
@Component("untagged")
class UntaggedQueue extends JobQueue {

    UntaggedQueue(RedisAdvancedClusterCommands<String, String> cluster) {
        super(cluster);
    }

    @Override
    public String pendingKey() {
        return "queue:pending";
    }

    @Override
    public String inflightKey() {
        return "queue:inflight";
    }
}
