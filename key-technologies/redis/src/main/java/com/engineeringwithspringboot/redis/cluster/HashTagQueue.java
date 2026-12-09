package com.engineeringwithspringboot.redis.cluster;

import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;
import org.springframework.stereotype.Component;

/**
 * ✅ {@code {queue}:pending} and {@code {queue}:inflight}: only the part in braces, the hash tag, is hashed,
 * so both keys share a slot (and a node) and LMOVE works. The price: everything tagged {@code {queue}} lives
 * on one node, so tag by something with many values (a user id), not by something global.
 */
@Component("hash-tag")
class HashTagQueue extends JobQueue {

    HashTagQueue(RedisAdvancedClusterCommands<String, String> cluster) {
        super(cluster);
    }

    @Override
    public String pendingKey() {
        return "{queue}:pending";
    }

    @Override
    public String inflightKey() {
        return "{queue}:inflight";
    }
}
