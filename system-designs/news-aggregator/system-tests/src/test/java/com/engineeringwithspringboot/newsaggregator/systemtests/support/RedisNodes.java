package com.engineeringwithspringboot.newsaggregator.systemtests.support;

import io.lettuce.core.RedisClient;
import java.util.LinkedHashMap;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;

/**
 * What each Redis node reports (episode 8): feed reads served, from {@code INFO commandstats}. And the primary's
 * outage: {@code docker pause}, which freezes the process with its connections open, as a hung host would.
 */
public final class RedisNodes {

    /** The commands a feed page reads with (the cache option's {@code ZRANGE ... BYLEX}, {@code HMGET}). */
    private static final String[] READS = {"zrange", "hmget"};

    private RedisNodes() {
    }

    /** Clears every node's command counters. */
    public static void resetStats() {
        for (var node : nodes().values()) {
            run(node, client -> client.connect().sync().configResetstat());
        }
    }

    /** Feed-read commands each node served since the last reset: primary, replica-1, replica-2. */
    public static Map<String, Long> reads() {
        var reads = new LinkedHashMap<String, Long>();
        nodes().forEach((name, node) -> reads.put(name, run(node, client -> {
            var info = client.connect().sync().info("commandstats");
            long calls = 0;
            for (var command : READS) {
                var m = java.util.regex.Pattern.compile("cmdstat_" + command + ":calls=(\\d+)").matcher(info);
                if (m.find()) {
                    calls += Long.parseLong(m.group(1));
                }
            }
            return calls;
        })));
        return reads;
    }

    /** How many members {@code key}'s sorted set has on each node: primary, replica-1, replica-2. */
    public static Map<String, Long> sizes(String key) {
        var sizes = new LinkedHashMap<String, Long>();
        nodes().forEach((name, node) -> sizes.put(name, run(node, client -> client.connect().sync().zcard(key))));
        return sizes;
    }

    public static void pausePrimary() {
        var container = Infra.REDIS_PRIMARY;
        container.getDockerClient().pauseContainerCmd(container.getContainerId()).exec();
    }

    public static void unpausePrimary() {
        var container = Infra.REDIS_PRIMARY;
        container.getDockerClient().unpauseContainerCmd(container.getContainerId()).exec();
    }

    private static Map<String, GenericContainer<?>> nodes() {
        var nodes = new LinkedHashMap<String, GenericContainer<?>>();
        nodes.put("primary", Infra.REDIS_PRIMARY);
        nodes.put("replica-1", Infra.REDIS_REPLICA_1);
        nodes.put("replica-2", Infra.REDIS_REPLICA_2);
        return nodes;
    }

    private static <T> T run(GenericContainer<?> node, java.util.function.Function<RedisClient, T> work) {
        var client = RedisClient.create(Infra.redisUri(node));
        try {
            return work.apply(client);
        } finally {
            client.shutdown();
        }
    }
}
