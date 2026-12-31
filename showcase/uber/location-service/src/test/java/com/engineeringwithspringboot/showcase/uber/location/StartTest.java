package com.engineeringwithspringboot.showcase.uber.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.location.support.Kafka;
import com.engineeringwithspringboot.showcase.uber.location.support.LocationTest;
import com.engineeringwithspringboot.showcase.uber.location.support.Redis;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Gap 10: it starts with no Redis server and no Kafka there, and is ready once all three servers are. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class StartTest extends LocationTest {

    private static final List<Redis> REDIS = Redis.threeNotStarted();
    private static final Kafka KAFKA = Kafka.notStarted();

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        registry.add("location.redis.nodes", () -> Redis.nodes(REDIS));
        registry.add("spring.kafka.bootstrap-servers", KAFKA::address);
    }

    @AfterAll
    static void stop() {
        REDIS.forEach(Redis::stop);
        KAFKA.stop();
    }

    @Test
    void beforeRedis(CapturedOutput output) {
        assertThat(alive()).isTrue();
        assertThat(ready()).isFalse();

        REDIS.get(0).start();
        REDIS.get(2).start();
        await().atMost(Duration.ofSeconds(10)).until(() -> output.getAll().contains("Redis 1 is back") && output.getAll().contains("Redis 3 is back"));
        assertThat(ready()).as("without the second").isFalse();

        REDIS.get(1).start();
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(50)).until(this::ready);

        REDIS.get(2).kill();
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(50)).until(() -> !ready());
        assertThat(alive()).isTrue();
        REDIS.get(2).start();
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(50)).until(this::ready);
        assertThat(output.getAll().split("Redis 3 isn't answering", -1)).as("once at the start, once when it was killed").hasSize(3);
        assertThat(output.getAll().split("Redis 2 isn't answering", -1)).hasSize(2);
        assertThat(output.getAll()).doesNotContain(Redis.PASSWORD);
    }
}
