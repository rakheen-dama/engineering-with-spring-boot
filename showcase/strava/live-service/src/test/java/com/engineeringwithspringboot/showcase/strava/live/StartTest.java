package com.engineeringwithspringboot.showcase.strava.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.live.support.Api;
import com.engineeringwithspringboot.showcase.strava.live.support.Kafka;
import com.engineeringwithspringboot.showcase.strava.live.support.LiveTest;
import com.engineeringwithspringboot.showcase.strava.live.support.Redis;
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
class StartTest extends LiveTest {

    private static final Redis REDIS = Redis.notStarted();
    private static final Kafka KAFKA = Kafka.notStarted();

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        registry.add("live.redis.port", REDIS::port);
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

    @Test
    void beforeRedisAndKafka(CapturedOutput output) {
        assertThat(new Api(managementPort).get(null, "/actuator/health/liveness").status()).isEqualTo(200);
        assertThat(ready()).isFalse();
        isProblem(api.get("ada", "/api/live"), 503, "live-unavailable");

        REDIS.start();
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(50)).until(this::ready);
        isProblem(api.get("ada", "/api/live"), 503, "being-rebuilt");
        assertThat(share("ada", update(newActivity(), "RECORDING", 0, 0, 1)).status()).as("a phone needs no friends").isEqualTo(204);
        assertThat(poll("ada", "ada", null).status()).isEqualTo(200);

        KAFKA.start();
        friends("ada", "ben");                                                   // needs the topic: the service declares it
        awaitApplied();
        awaitCopied();
        assertThat(poll("ben", "ada", null).status()).isEqualTo(200);
        assertThat(output.getAll().split("Redis isn't answering", -1)).hasSize(2);
        assertThat(output.getAll().split("Redis is back", -1)).hasSize(2);
    }
}
