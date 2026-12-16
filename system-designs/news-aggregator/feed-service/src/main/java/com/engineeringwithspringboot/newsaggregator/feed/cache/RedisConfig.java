package com.engineeringwithspringboot.newsaggregator.feed.cache;

import com.engineeringwithspringboot.newsaggregator.feed.FeedProperties;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Plain Lettuce: one client, one connection; every command has {@code feed.redis.timeout}. */
@Configuration
class RedisConfig {

    @Bean(destroyMethod = "shutdown")
    RedisClient redisClient(FeedProperties properties) {
        var client = RedisClient.create();
        client.setOptions(ClientOptions.builder()
                .timeoutOptions(TimeoutOptions.enabled(properties.redis().timeout()))
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .build());
        return client;
    }

    @Bean
    RedisReads redisReads(FeedProperties properties) {
        return switch (properties.redis().reads()) {
            case PRIMARY -> new PrimaryReads();
            case REPLICAS, NEAR_CACHE -> new ReplicaReads();      // the near-cache sits on top (FeedReaders)
        };
    }

    @Bean(destroyMethod = "close")
    StatefulRedisConnection<String, String> redisConnection(RedisClient client, RedisReads reads,
                                                            FeedProperties properties) {
        var nodes = properties.redis().nodes().stream().map(uri -> {
            var node = RedisURI.create(uri);
            node.setTimeout(properties.redis().timeout());
            return node;
        }).toList();
        return reads.connect(client, nodes);
    }
}
