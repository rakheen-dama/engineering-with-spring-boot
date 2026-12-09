package com.engineeringwithspringboot.redis.cluster;

import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;
import org.springframework.stereotype.Component;

/** ❌ One key, {@code product:<id>}: one slot, one node takes every read of a hot product. */
@Component("hot-single")
class SingleKeyReads implements ProductReads {

    private final RedisAdvancedClusterCommands<String, String> cluster;

    SingleKeyReads(RedisAdvancedClusterCommands<String, String> cluster) {
        this.cluster = cluster;
    }

    @Override
    public void save(String id, String json) {
        cluster.set("product:" + id, json);
    }

    @Override
    public String read(String id) {
        return cluster.get("product:" + id);
    }
}
