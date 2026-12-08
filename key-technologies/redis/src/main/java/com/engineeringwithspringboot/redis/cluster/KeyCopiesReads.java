package com.engineeringwithspringboot.redis.cluster;

import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/**
 * ✅ Write the product to N keys, {@code product:<id>:copy:0..N-1}. Different names hash to different slots,
 * so the copies spread over the nodes; each read picks one at random. Reads scale with nodes; the costs
 * are N writes per update (and a moment where copies disagree) and N times the memory.
 */
@Component("hot-copies")
class KeyCopiesReads implements ProductReads {

    static final int COPIES = 12;

    private final RedisAdvancedClusterCommands<String, String> cluster;

    KeyCopiesReads(RedisAdvancedClusterCommands<String, String> cluster) {
        this.cluster = cluster;
    }

    static String copy(String id, int i) {
        return "product:" + id + ":copy:" + i;
    }

    @Override
    public void save(String id, String json) {
        for (int i = 0; i < COPIES; i++) cluster.set(copy(id, i), json);
    }

    @Override
    public String read(String id) {
        return cluster.get(copy(id, ThreadLocalRandom.current().nextInt(COPIES)));
    }
}
