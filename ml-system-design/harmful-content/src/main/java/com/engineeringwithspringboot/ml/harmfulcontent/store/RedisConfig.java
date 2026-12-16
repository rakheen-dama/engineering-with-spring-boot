package com.engineeringwithspringboot.ml.harmfulcontent.store;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** One Lettuce connection to the online store; its sync commands are thread-safe (and pipelined under load). */
@Configuration(proxyBeanMethods = false)
public class RedisConfig {

    @Bean(destroyMethod = "shutdown")
    RedisClient redisClient(@Value("${ewsb.redis}") String uri) {
        return RedisClient.create(uri);
    }

    @Bean(destroyMethod = "close")
    StatefulRedisConnection<String, String> redisConnection(RedisClient client) {
        return client.connect();
    }

    @Bean
    RedisCommands<String, String> redis(StatefulRedisConnection<String, String> connection) {
        return connection.sync();
    }
}
