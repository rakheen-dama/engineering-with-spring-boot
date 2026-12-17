package com.engineeringwithspringboot.topk.reads;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.InstantSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/** Redis as topk-service's own user (keys under topk:* only), and episode 2's option. */
@Configuration
class ReadsConfig {

    @Bean(destroyMethod = "shutdown")
    RedisClient redisClient(TopKProperties properties) {
        var redis = properties.redis();
        return RedisClient.create(RedisURI.builder(RedisURI.create(redis.uri()))
                .withAuthentication(redis.username(), redis.password().toCharArray())
                .withTimeout(redis.timeout()).build());
    }

    @Bean(destroyMethod = "close")
    StatefulRedisConnection<String, String> redisConnection(RedisClient client) {
        return client.connect();
    }

    @Bean
    RedisCommands<String, String> redis(StatefulRedisConnection<String, String> connection) {
        return connection.sync();
    }

    @Bean
    Reads reads(TopKProperties properties, RedisCommands<String, String> redis, CounterClient counter,
                InstantSource clock, JsonMapper json, ObjectProvider<CacheMissHook> hooks) {
        var prefix = properties.redis().prefix();
        return switch (properties.reads()) {
            case ON_DEMAND -> new OnDemandReads(counter);
            case CACHE_ASIDE -> new CacheAsideReads(redis, counter, clock, json, prefix, properties.cacheTtl(),
                    hooks.orderedStream().toList());
            case PRECOMPUTED -> new PrecomputedReads(redis, json, prefix);
        };
    }
}
