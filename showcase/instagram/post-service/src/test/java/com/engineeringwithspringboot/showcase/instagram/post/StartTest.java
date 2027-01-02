package com.engineeringwithspringboot.showcase.instagram.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.post.support.Api;
import com.engineeringwithspringboot.showcase.instagram.post.support.Containers;
import java.net.URI;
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
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/** Gap 6: it starts while DynamoDB is down, says so, and is ready once DynamoDB is there; one log line when it goes and one when it is back. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=post-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false", "LOG_FORMAT=",
        "POST_REDIS_PASSWORD=test-redis-password",
        "POST_STORAGE_SECRET=test-storage-secret",
        "GATEWAY_TO_POST_TOKEN=test-token-gateway",
        "FEED_TO_POST_TOKEN=test-token-feed-service",
        "PROCESSING_TO_POST_TOKEN=test-token-processing"})
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class StartTest {

    private static final int DYNAMODB = Containers.freePort();
    private static final GenericContainer<?> STORE = new GenericContainer<>("amazon/dynamodb-local:3.3.2")
            .withExposedPorts(8000).withCreateContainerCmdModifier(Containers.limits(512, DYNAMODB, 8000))
            .withCommand("-Xmx192m", "-jar", "DynamoDBLocal.jar", "-inMemory", "-disableTelemetry")
            .waitingFor(Wait.forListeningPorts(8000)).withStartupTimeout(Duration.ofMinutes(2));

    @LocalManagementPort
    int managementPort;

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("DYNAMODB_URL", () -> "http://127.0.0.1:" + DYNAMODB);
        registry.add("SQS_URL", () -> "http://127.0.0.1:1");            // what it sends waits in the stream
        registry.add("REDIS_NODES", () -> "127.0.0.1:1,127.0.0.1:1,127.0.0.1:1");
        registry.add("STORAGE_URL", () -> "http://127.0.0.1:1");
    }

    @AfterAll
    static void stop() {
        STORE.stop();
    }

    @Test
    void beforeDynamoDB(CapturedOutput output) {
        assertThat(alive()).isTrue();
        assertThat(ready()).isFalse();
        await().atMost(Duration.ofSeconds(10)).until(() -> output.getAll().contains("DynamoDB isn't answering"));

        STORE.start();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).until(this::ready);
        await("back, after a while without a failure").atMost(Duration.ofSeconds(20)).until(() -> output.getAll().contains("DynamoDB is back"));
        assertThat(output.getAll()).contains("table posts created", "table drafts created", "table stream-positions created");

        try (var dynamoDb = DynamoDbClient.builder().endpointOverride(URI.create("http://127.0.0.1:" + DYNAMODB)).region(Region.EU_WEST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("postservice", "local"))).build()) {
            assertThat(dynamoDb.describeTimeToLive(b -> b.tableName("drafts")).timeToLiveDescription().attributeName()).isEqualTo("expires_at");
        }

        Containers.kill(STORE);
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100)).until(() -> !ready());
        assertThat(alive()).isTrue();
        Containers.start(STORE);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(this::ready);
        assertThat(output.getAll().split("DynamoDB isn't answering", -1)).as("once at the start, once when it was killed").hasSize(3);
    }

    private boolean alive() {
        return new Api(managementPort).get(null, "/actuator/health/liveness").status() == 200;
    }

    private boolean ready() {
        return new Api(managementPort).get(null, "/actuator/health/readiness").status() == 200;
    }
}
