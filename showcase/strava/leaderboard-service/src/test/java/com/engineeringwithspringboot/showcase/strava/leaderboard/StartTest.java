package com.engineeringwithspringboot.showcase.strava.leaderboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Api;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.BoardTest;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Kafka;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Redis;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Gap 5: it starts with neither Redis nor Kafka there, and connects when they come. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class StartTest extends BoardTest {

    private static final Redis REDIS = Redis.notStarted();
    private static final Kafka KAFKA = Kafka.notStarted();
    private static String database;

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        database = own(registry, REDIS::port);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::address);
    }

    @AfterAll
    static void stop() {
        REDIS.stop();
        KAFKA.stop();
    }

    @Override
    protected Redis redis() {
        return REDIS;
    }

    @Override
    protected Kafka kafka() {
        return KAFKA;
    }

    @Override
    protected String database() {
        return database;
    }

    @Test
    void beforeRedisAndKafka(CapturedOutput output) throws Exception {
        assertThat(new Api(managementPort).get(null, "/actuator/health/liveness").status()).isEqualTo(200);
        assertThat(ready()).isFalse();
        isProblem(board("ada", "RUN", "world", "all-time", 10), 503, "leaderboards-unavailable");

        REDIS.start();
        awaitBuilt();
        assertThat(places(board("ada", "RUN", "world", "week", 10))).isEmpty();

        KAFKA.start();
        send(activity("ada", "GB", "RUN", 0, 500));                              // needs the topic: the service declares it
        awaitApplied();
        boardsAreTrue("world", "GB");
        try (var admin = KAFKA.admin()) {
            assertThat(admin.describeTopics(java.util.List.of(topic)).allTopicNames().get().get(topic).partitions()).hasSize(4);
        }
        assertThat(output.getAll().split("Redis isn't answering", -1)).hasSize(2);
        assertThat(output.getAll().split("Redis is back", -1)).hasSize(2);
    }
}
