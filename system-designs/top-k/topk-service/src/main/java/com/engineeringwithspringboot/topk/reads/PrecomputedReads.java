package com.engineeringwithspringboot.topk.reads;

import io.lettuce.core.api.sync.RedisCommands;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 2: the source's "great" option. counter-service computes every window's top 1,000 on a schedule and
 * publishes it; {@link SnapshotListener} keeps the newest in Redis; a read is one GET and never reaches
 * counter-service. However many readers, the shards see one computation per window per publish interval.
 */
final class PrecomputedReads implements Reads {

    private final RedisCommands<String, String> redis;
    private final JsonMapper json;
    private final String prefix;

    PrecomputedReads(RedisCommands<String, String> redis, JsonMapper json, String prefix) {
        this.redis = redis;
        this.json = json;
        this.prefix = prefix;
    }

    @Override
    public TopK read(Window window, int k) {
        var snapshot = redis.get(snapshotKey(prefix, window.key));
        if (snapshot == null) {
            throw new Unavailable("no snapshot of " + window.key + " (yet, or it expired)", null);
        }
        return json.readValue(snapshot, TopK.class).first(k);
    }

    static String snapshotKey(String prefix, String window) {
        return prefix + "snap:" + window;
    }
}
