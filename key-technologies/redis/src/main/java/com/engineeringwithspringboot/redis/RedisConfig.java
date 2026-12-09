package com.engineeringwithspringboot.redis;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.cluster.RedisClusterClient;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Plain Lettuce. One connection is shared by every request: Lettuce connections are thread-safe and
 * pipeline commands from many threads, which is also why a read-then-write from two threads interleaves.
 * Anything that blocks a connection (SUBSCRIBE, XREAD BLOCK) opens its own from {@link RedisClient}.
 */
@Configuration(proxyBeanMethods = false)
class RedisConfig {

    @Bean(destroyMethod = "shutdown")
    ClientResources clientResources() {
        return DefaultClientResources.create();
    }

    @Bean(destroyMethod = "shutdown")
    RedisClient redisClient(ClientResources resources, RedisEndpoints endpoints) {
        return RedisClient.create(resources, endpoints.primary());
    }

    @Bean(destroyMethod = "close")
    StatefulRedisConnection<String, String> redisConnection(RedisClient client) {
        return client.connect();
    }

    @Bean
    RedisCommands<String, String> redis(StatefulRedisConnection<String, String> connection) {
        return connection.sync();
    }

    /** Learns the slot map from the seeds and follows MOVED replies on its own. */
    @Bean(destroyMethod = "shutdown")
    RedisClusterClient clusterClient(ClientResources resources, RedisEndpoints endpoints) {
        return RedisClusterClient.create(resources, endpoints.cluster().stream().map(RedisURI::create).toList());
    }

    @Bean(destroyMethod = "close")
    StatefulRedisClusterConnection<String, String> clusterConnection(RedisClusterClient client) {
        return client.connect();
    }

    @Bean
    RedisAdvancedClusterCommands<String, String> cluster(StatefulRedisClusterConnection<String, String> connection) {
        return connection.sync();
    }
}
