package com.engineeringwithspringboot.consistenthashing.cache;

import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.placement.Layout;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * A cache spread over the nodes by a {@link Layout}, read cache-aside: a miss is loaded from the source
 * (the database, in a real system) and written to the key's owner. Bulk calls group keys by owner and send
 * one {@code MGET}/{@code MSET} per batch; Redis counts every key of an {@code MGET} as a hit or a miss.
 */
@Component
public class ShardedCache {

    private static final int BATCH = 1_000;

    private final CacheNodes nodes;

    public ShardedCache(CacheNodes nodes) {
        this.nodes = nodes;
    }

    public void put(Layout layout, String key, String value) {
        nodes.redis(layout.owner(key)).set(key, value);
    }

    public String get(Layout layout, String key) {
        return nodes.redis(layout.owner(key)).get(key);
    }

    /** Writes every entry to its owner. */
    public void writeAll(Layout layout, Map<String, String> entries) {
        byOwner(layout, entries.keySet()).forEach((node, keys) -> {
            for (var batch : batches(keys)) {
                var values = new LinkedHashMap<String, String>();
                for (var key : batch) values.put(key, entries.get(key));
                nodes.redis(node).mset(values);
            }
        });
    }

    /** Reads every key once from its owner; each miss is loaded from {@code source} and written to that owner. Returns the misses. */
    public long readThrough(Layout layout, Collection<String> keys, Function<String, String> source) {
        long misses = 0;
        for (var entry : byOwner(layout, keys).entrySet()) {
            var redis = nodes.redis(entry.getKey());
            for (var batch : batches(entry.getValue())) {
                var refill = new HashMap<String, String>();
                for (var kv : redis.mget(batch.toArray(String[]::new))) {
                    if (!kv.hasValue()) refill.put(kv.getKey(), source.apply(kv.getKey()));
                }
                if (!refill.isEmpty()) redis.mset(refill);
                misses += refill.size();
            }
        }
        return misses;
    }

    private static Map<String, List<String>> byOwner(Layout layout, Collection<String> keys) {
        return keys.stream().collect(Collectors.groupingBy(layout::owner, LinkedHashMap::new, Collectors.toList()));
    }

    private static List<List<String>> batches(List<String> keys) {
        var batches = new ArrayList<List<String>>();
        for (int i = 0; i < keys.size(); i += BATCH) batches.add(keys.subList(i, Math.min(i + BATCH, keys.size())));
        return batches;
    }
}
