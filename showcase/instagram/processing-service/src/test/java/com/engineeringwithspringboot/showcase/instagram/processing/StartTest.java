package com.engineeringwithspringboot.showcase.instagram.processing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.processing.support.Api;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Containers;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Films;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** Gap 6: it starts while Temporal is down, says so, and is ready once Temporal is there; one log line when it goes and one when it is back. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=processing-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false", "LOG_FORMAT=", "PRLIMIT=", "CHOOM=", "WORK_DIR=build/work-start",
        "PROCESSING_STORAGE_SECRET=test-storage-secret",
        "GATEWAY_TO_PROCESSING_TOKEN=test-token-gateway",
        "STORAGE_EVENTS_TOKEN=test-token-of-storage",
        "PROCESSING_TO_POST_TOKEN=test-token-at-post-service"})
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class StartTest {

    private static final int TEMPORAL = Containers.freePort();
    private static final GenericContainer<?> STORE = new GenericContainer<>("temporalio/temporal:1.10.1")
            .withExposedPorts(7233).withCreateContainerCmdModifier(Containers.limits(384, TEMPORAL, 7233))
            .withCommand("server", "start-dev", "--ip", "0.0.0.0")
            .waitingFor(Wait.forListeningPorts(7233)).withStartupTimeout(Duration.ofMinutes(2));

    @LocalManagementPort
    int managementPort;

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("TEMPORAL_ADDRESS", () -> "127.0.0.1:" + TEMPORAL);
        registry.add("FFMPEG", () -> Films.tool("ffmpeg"));
        registry.add("FFPROBE", () -> Films.tool("ffprobe"));
    }

    @AfterAll
    static void stop() {
        STORE.stop();
    }

    @Test
    void beforeTemporal(CapturedOutput output) {
        assertThat(alive()).isTrue();
        assertThat(ready()).isFalse();
        await().atMost(Duration.ofSeconds(10)).until(() -> output.getAll().contains("Temporal isn't answering"));

        STORE.start();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).until(this::ready);
        // At the first answer after 10 s without a failure: here the probe's.
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).until(() -> ready() && output.getAll().contains("Temporal is back"));

        Containers.kill(STORE);
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100)).until(() -> !ready());
        assertThat(alive()).isTrue();
        Containers.start(STORE);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(this::ready);
        assertThat(output.getAll().split("Temporal isn't answering", -1)).as("once at the start, once when it was killed").hasSize(3);
    }

    private boolean alive() {
        return new Api(managementPort).get(null, "/actuator/health/liveness").status() == 200;
    }

    private boolean ready() {
        return new Api(managementPort).get(null, "/actuator/health/readiness").status() == 200;
    }
}
