package com.engineeringwithspringboot.showcase.instagram.follow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Api;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Calls;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Dynamo;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ListTablesRequest;

/** A DynamoDB that answers and doesn't have the tables yet. The order of the tests is the service's life. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=follow-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false", "LOG_FORMAT=", "FOLLOW_ACCESS_KEY=tablestest", "SQS_URL=http://127.0.0.1:1",
        "GATEWAY_TO_FOLLOW_TOKEN=test-token-gateway",
        "FEED_TO_FOLLOW_TOKEN=test-token-feed-service"})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class TablesTest {

    private static final DynamoDbClient DYNAMODB = DynamoDbClient.builder().endpointOverride(URI.create(Dynamo.url())).region(Region.EU_WEST_1)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("tablestest", "local"))).build();
    private static Calls.Watch nobodyMakesThem;

    @LocalServerPort
    int port;
    private Api api;

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        nobodyMakesThem = Calls.before(call -> call instanceof ListTablesRequest, call -> {
            throw SdkClientException.create("held (test)");
        });
        registry.add("DYNAMODB_URL", Dynamo::url);
    }

    @AfterAll
    static void close() {
        nobodyMakesThem.close();
        DYNAMODB.close();
    }

    @BeforeEach
    void connect() {
        api = new Api(port);
    }

    /** An answer: this DynamoDB has the tables, and nobody in them. */
    private boolean nobodyIsKnown() {
        return "person-unknown".equals(api.get("ana", "/api/people").code());
    }

    private void saysThatItCantNow() {
        var reply = api.get("ana", "/api/people");
        assertThat(reply.status()).isEqualTo(503);
        assertThat(reply.code()).isEqualTo("database-unavailable");
        assertThat(reply.headers().firstValue("Retry-After")).contains("1");
    }

    @Test
    @Order(1)
    void untilTheyAreThereItSaysSo(CapturedOutput output) {
        saysThatItCantNow();
        assertThat(output.getAll()).doesNotContain("ERROR");
    }

    @Test
    @Order(2)
    void oneThatIsGoneIsMadeAgain(CapturedOutput output) {
        nobodyMakesThem.close();
        await().atMost(Duration.ofSeconds(20)).until(this::nobodyIsKnown);
        DYNAMODB.deleteTable(b -> b.tableName("accounts"));
        saysThatItCantNow();
        await().atMost(Duration.ofSeconds(20)).until(this::nobodyIsKnown);
        assertThat(output.getAll()).doesNotContain("ERROR");
    }
}
