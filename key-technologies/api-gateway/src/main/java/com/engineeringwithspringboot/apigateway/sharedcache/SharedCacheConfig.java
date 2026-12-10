package com.engineeringwithspringboot.apigateway.sharedcache;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Episodes 9-10: a text connection to the same Redis the rate limiter uses. */
@Configuration(proxyBeanMethods = false)
class SharedCacheConfig {

    @Bean(destroyMethod = "close")
    StatefulRedisConnection<String, String> cacheConnection(RedisClient client) {
        return client.connect();
    }

    @Bean
    RedisStore redisStore(StatefulRedisConnection<String, String> cacheConnection) {
        return new RedisStore(cacheConnection.sync());
    }
}
