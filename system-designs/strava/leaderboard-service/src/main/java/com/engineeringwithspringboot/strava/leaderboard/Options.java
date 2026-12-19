package com.engineeringwithspringboot.strava.leaderboard;

import com.engineeringwithspringboot.strava.leaderboard.board.BoardUpdates;
import com.engineeringwithspringboot.strava.leaderboard.board.Boards;
import com.engineeringwithspringboot.strava.leaderboard.board.IncrementUpdates;
import com.engineeringwithspringboot.strava.leaderboard.board.RecomputeUpdates;
import com.engineeringwithspringboot.strava.leaderboard.effort.Efforts;
import com.engineeringwithspringboot.strava.leaderboard.read.NightlyTotals;
import com.engineeringwithspringboot.strava.leaderboard.read.QueryTotals;
import com.engineeringwithspringboot.strava.leaderboard.read.SortedSetTotals;
import com.engineeringwithspringboot.strava.leaderboard.read.Totals;
import com.engineeringwithspringboot.strava.leaderboard.window.ActivityScanWindows;
import com.engineeringwithspringboot.strava.leaderboard.window.DayBucketWindows;
import com.engineeringwithspringboot.strava.leaderboard.window.Windows;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;

/** The episodes' options, each chosen by one property (LeaderboardProperties); Redis as this service's own user. */
@Configuration
class Options {

    @Bean
    Totals totals(LeaderboardProperties properties, JdbcClient db, TransactionTemplate tx, Boards boards) {
        return switch (properties.read()) {
            case QUERY -> new QueryTotals(db);
            case NIGHTLY -> new NightlyTotals(db, tx);
            case SORTED_SET -> new SortedSetTotals(boards);
        };
    }

    @Bean
    BoardUpdates boardUpdates(LeaderboardProperties properties, Boards boards, Efforts efforts) {
        return switch (properties.apply()) {
            case INCREMENT -> new IncrementUpdates(boards);
            case RECOMPUTE -> new RecomputeUpdates(boards, efforts);
        };
    }

    @Bean
    Windows windows(LeaderboardProperties properties, RedisCommands<String, String> redis, Boards boards) {
        var prefix = properties.redis().prefix();
        return switch (properties.window()) {
            case ACTIVITY_SCAN -> new ActivityScanWindows(redis, prefix);
            case DAY_BUCKETS -> new DayBucketWindows(redis, boards, prefix, properties.unionTtl());
        };
    }

    @Bean(destroyMethod = "shutdown")
    RedisClient redisClient(LeaderboardProperties properties) {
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

    /** activity-service's topic, declared here too with the same partitions: whoever starts first creates it. */
    @Bean
    NewTopic activitiesTopic(LeaderboardProperties properties) {
        var topics = properties.topics();
        return TopicBuilder.name(topics.activities()).partitions(topics.partitions()).replicas(1).build();
    }

    /**
     * An event that can't be applied now (Redis or Postgres is down) is tried again until it can: by default Spring
     * Kafka gives up after ten attempts and goes on, and the activity would never count. One that can't be read at
     * all is logged and skipped.
     */
    @Bean
    DefaultErrorHandler retryUntilApplied() {
        var handler = new DefaultErrorHandler(new FixedBackOff(1_000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(JacksonException.class);
        return handler;
    }
}
