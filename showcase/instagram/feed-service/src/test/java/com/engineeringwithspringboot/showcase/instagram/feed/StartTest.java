package com.engineeringwithspringboot.showcase.instagram.feed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.feed.support.Api;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Containers;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/** Gap 6: it starts while DynamoDB is down, says so, and is ready once DynamoDB is there; one log line when it goes and one when it is back. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=feed-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false", "LOG_FORMAT=",
        "GATEWAY_TO_FEED_TOKEN=test-token-gateway",
        "FEED_TO_POST_TOKEN=test-token-at-post-service",
        "FEED_TO_FOLLOW_TOKEN=test-token-at-follow-service"})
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
        registry.add("SQS_URL", () -> "http://127.0.0.1:1");            // readers don't notice, workers wait
    }

    @AfterAll
    static void stop() {
        STORE.stop();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ATable {

        @Bean
        CreateTableRequest things() {
            return CreateTableRequest.builder().tableName("things").billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(AttributeDefinition.builder().attributeName("id").attributeType(ScalarAttributeType.S).build())
                    .keySchema(KeySchemaElement.builder().attributeName("id").keyType(KeyType.HASH).build()).build();
        }
    }

    @Test
    void beforeDynamoDB(CapturedOutput output) {
        assertThat(alive()).isTrue();
        assertThat(ready()).isFalse();
        await().atMost(Duration.ofSeconds(10)).until(() -> output.getAll().contains("DynamoDB isn't answering"));

        STORE.start();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).until(this::ready);
        await("back, after a while without a failure").atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
                .until(() -> ready() && output.getAll().contains("DynamoDB is back"));
        assertThat(output.getAll()).contains("table things created");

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
