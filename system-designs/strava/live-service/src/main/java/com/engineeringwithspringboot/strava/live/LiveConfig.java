package com.engineeringwithspringboot.strava.live;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;

/** Redis as live-service's own user (keys under live:* only), the topic it reads, and episode 8's option. */
@Configuration
class LiveConfig {

    @Bean(destroyMethod = "shutdown")
    RedisClient redisClient(LiveProperties properties) {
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
    Poll poll(LiveProperties properties) {
        return switch (properties.poll()) {
            case FULL_ROUTE -> new FullRoutePoll();
            case SINCE_CURSOR -> new SinceCursorPoll();
        };
    }

    /** An event that Redis can't take now is tried until it can: skipped, a friend would stay locked out. */
    @Bean
    DefaultErrorHandler retryUntilApplied() {
        var handler = new DefaultErrorHandler(new FixedBackOff(1_000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(JacksonException.class);
        return handler;
    }

    /** activity-service's topic, declared here too with the same settings: whoever starts first creates it. */
    @Bean
    NewTopic friendshipsTopic(LiveProperties properties) {
        return TopicBuilder.name(properties.topics().friendships()).partitions(1).replicas(1)
                .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT).build();
    }
}
