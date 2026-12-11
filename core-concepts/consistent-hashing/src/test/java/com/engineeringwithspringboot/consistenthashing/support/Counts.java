package com.engineeringwithspringboot.consistenthashing.support;

import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.ToLongFunction;

/** Per-node counts read from the nodes themselves, in member order, for assertions and their messages. */
public final class Counts {

    private Counts() {
    }

    public static Map<String, Long> keys(CacheNodes nodes, Collection<String> members) {
        return per(members, node -> nodes.redis(node).dbsize());
    }

    public static Map<String, Long> misses(CacheNodes nodes, Collection<String> members) {
        return per(members, node -> nodes.stats(node).misses());
    }

    public static Map<String, Long> calls(CacheNodes nodes, Collection<String> members, String... commands) {
        return per(members, node -> {
            var info = nodes.info(node, "commandstats");
            long calls = 0;
            for (var command : commands) calls += info.calls(command);
            return calls;
        });
    }

    public static long total(Map<String, Long> counts) {
        return counts.values().stream().mapToLong(Long::longValue).sum();
    }

    public static long max(Map<String, Long> counts) {
        return counts.values().stream().mapToLong(Long::longValue).max().orElse(0);
    }

    private static Map<String, Long> per(Collection<String> members, ToLongFunction<String> count) {
        var counts = new LinkedHashMap<String, Long>();
        for (var node : members) counts.put(node, count.applyAsLong(node));
        return counts;
    }
}
