package com.engineeringwithspringboot.consistenthashing.nodes;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.resource.ClientResources;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * The cache nodes: standalone Redis servers that know nothing about each other. One Lettuce client per node.
 * A command to a node that stops answering fails after {@code ewsb.command-timeout}; a node that is
 * disconnected rejects commands at once. Callers that see a node fail mark it down, as a failure detector would.
 */
@Component
public class CacheNodes implements DisposableBean {

    private final ClientResources resources;
    private final Duration timeout;
    private final List<String> names = new ArrayList<>();
    private final Map<String, Connected> nodes = new ConcurrentHashMap<>();
    private final Set<String> down = ConcurrentHashMap.newKeySet();

    private record Connected(String uri, RedisClient client, StatefulRedisConnection<String, String> connection) {
    }

    public CacheNodes(ClientResources resources, NodeSettings settings) {
        this.resources = resources;
        this.timeout = settings.commandTimeout();
        for (int i = 0; i < settings.nodes().size(); i++) {
            names.add(NodeSettings.name(i));
            connect(NodeSettings.name(i), settings.nodes().get(i));
        }
    }

    /** {@code node-1}, {@code node-2}, ... */
    public List<String> names() {
        return List.copyOf(names);
    }

    public RedisCommands<String, String> redis(String node) {
        var connected = nodes.get(node);
        if (connected == null) throw new IllegalArgumentException("no node " + node + ", expected one of " + names);
        return connected.connection().sync();
    }

    public String uri(String node) {
        return nodes.get(node).uri();
    }

    /** Points a node's name at another server, e.g. a replacement for one that died. */
    public void replace(String node, String uri) {
        var old = connect(node, uri);
        if (old != null) close(old);
        down.remove(node);
    }

    public void markDown(String node) {
        down.add(node);
    }

    public boolean isDown(String node) {
        return down.contains(node);
    }

    /** Empties every live node and resets the counters it reports. A node that fails is marked down. */
    public void flushAll() {
        forEachLive(node -> {
            redis(node).flushall();
            redis(node).configResetstat();
        });
    }

    /** {@code CONFIG RESETSTAT} on every live node, so the next counts start from zero. A node that fails is marked down. */
    public void resetStats() {
        forEachLive(node -> redis(node).configResetstat());
    }

    public RedisInfo info(String node, String section) {
        return RedisInfo.read(redis(node), section);
    }

    /** What the node reports, or {@link NodeStats#unavailable} if it is down or fails to answer (it is then marked down). */
    public NodeStats stats(String node) {
        if (isDown(node)) return NodeStats.unavailable(node);
        try {
            var stats = info(node, "stats");
            return new NodeStats(node, true, redis(node).dbsize(), stats.number("keyspace_hits"), stats.number("keyspace_misses"));
        } catch (RedisException e) {
            markDown(node);
            return NodeStats.unavailable(node);
        }
    }

    private void forEachLive(Consumer<String> action) {
        for (var node : names) {
            if (isDown(node)) continue;
            try {
                action.accept(node);
            } catch (RedisException e) {
                markDown(node);
            }
        }
    }

    private Connected connect(String node, String uri) {
        var redisUri = RedisURI.create(uri);
        redisUri.setTimeout(timeout);
        var client = RedisClient.create(resources, redisUri);
        client.setOptions(ClientOptions.builder()
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .build());
        StatefulRedisConnection<String, String> connection;
        try {
            connection = client.connect();
        } catch (RuntimeException e) {
            client.shutdown();  // every RedisClient must be shut down, connected or not
            throw e;
        }
        return nodes.put(node, new Connected(uri, client, connection));
    }

    private static void close(Connected connected) {
        connected.connection().close();
        connected.client().shutdown();
    }

    @Override
    public void destroy() {
        nodes.values().forEach(CacheNodes::close);
    }
}
