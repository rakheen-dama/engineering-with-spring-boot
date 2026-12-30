package com.engineeringwithspringboot.uber.location.redis;

import com.engineeringwithspringboot.uber.location.LocationProperties;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Independent Redis servers, the shards, as location-service's own user. */
public class RedisNodes implements AutoCloseable {

    private final List<RedisClient> clients = new ArrayList<>();
    private final List<StatefulRedisConnection<String, String>> connections = new ArrayList<>();
    private final Duration timeout;

    public RedisNodes(LocationProperties.Redis properties) {
        this.timeout = properties.timeout();
        for (var node : properties.nodes()) {
            var client = RedisClient.create(RedisURI.builder(RedisURI.create(node))
                    .withAuthentication(properties.username(), properties.password().toCharArray())
                    .withTimeout(timeout).build());
            clients.add(client);
            connections.add(client.connect());
        }
    }

    public int count() {
        return connections.size();
    }

    RedisAsyncCommands<String, String> shard(int index) {
        return connections.get(index).async();
    }

    Duration timeout() {
        return timeout;
    }

    @Override
    public void close() {
        connections.forEach(StatefulRedisConnection::close);
        clients.forEach(client -> client.shutdown(Duration.ZERO, Duration.ofSeconds(2)));
    }
}
