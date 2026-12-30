package com.engineeringwithspringboot.showcase.uber.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.ride.support.Kafka;
import com.engineeringwithspringboot.showcase.uber.ride.support.RideTest;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** It starts without Kafka, is ready (it can decide without it), and declares its topics when Kafka comes. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class StartTest extends RideTest {

    private static final Kafka KAFKA = Kafka.notStarted();

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::address);
    }

    @AfterAll
    static void stop() {
        KAFKA.stop();
    }

    @Test
    void beforeKafka(CapturedOutput output) {
        assertThat(alive()).isTrue();
        assertThat(ready()).isTrue();
        await().atMost(Duration.ofSeconds(20)).until(() -> output.getAll().contains("Kafka isn't answering"));

        KAFKA.start();
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).until(() -> output.getAll().contains("Kafka is back"));
        for (var topic : new String[] {"uber.ride-requests", "uber.ride-updates", "uber.drivers"}) {
            assertThat(KAFKA.ends(topic)).as(topic).hasSize(4);
        }
        assertThat(alive()).isTrue();
        assertThat(output.getAll().split("isn't answering", -1)).as("one line when it goes").hasSize(2);
    }
}
