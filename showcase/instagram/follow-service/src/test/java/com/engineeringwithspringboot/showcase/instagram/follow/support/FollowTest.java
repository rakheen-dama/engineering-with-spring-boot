package com.engineeringwithspringboot.showcase.instagram.follow.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.showcase.instagram.follow.stores.Tables;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/** The service with a real DynamoDB and a real queue. An account is popular from 3 followers. No trace leaves it, but each request has one. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=follow-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "TRACING_SAMPLING=0.0", "LOG_FORMAT=", "POPULAR_FROM=3",
        "GATEWAY_TO_FOLLOW_TOKEN=test-token-gateway",
        "FEED_TO_FOLLOW_TOKEN=test-token-feed-service"})
public abstract class FollowTest {

    protected static final String FEED = "test-token-feed-service";
    private static final AtomicInteger PEOPLE = new AtomicInteger();

    @LocalServerPort
    int port;
    @Autowired
    Tables tables;
    @Autowired
    protected DynamoDbClient dynamoDb;
    protected Api api;

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("DYNAMODB_URL", Dynamo::url);
        registry.add("SQS_URL", Queues::url);
    }

    @BeforeEach
    void connect() {
        api = new Api(port);
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(50)).until(tables::there);
    }

    /** An account nobody else uses; its id starts with {@code name}. */
    protected String somebody(String name) {
        var id = name + "-" + PEOPLE.incrementAndGet();
        dynamoDb.putItem(b -> b.tableName("accounts").item(Map.of("user_id", fromS(id), "name", fromS(name),
                "followers", fromN("0"), "following", fromN("0"))));
        return id;
    }

    protected Api.Reply follow(String me, String them) {
        return api.send("PUT", Api.GATEWAY, me, "/api/people/" + them + "/follow", null);
    }

    protected Api.Reply unfollow(String me, String them) {
        return api.send("DELETE", Api.GATEWAY, me, "/api/people/" + them + "/follow", null);
    }

    /** As feed-service asks. */
    protected Api.Reply ask(String path) {
        return api.send("GET", FEED, null, path, null);
    }

    protected Map<String, AttributeValue> account(String id) {
        return dynamoDb.getItem(b -> b.tableName("accounts").key(Map.of("user_id", fromS(id))).consistentRead(true)).item();
    }

    protected long followers(String id) {
        return Long.parseLong(account(id).get("followers").n());
    }

    protected long following(String id) {
        return Long.parseLong(account(id).get("following").n());
    }

    /** Rows in {@code follows} that end at this person. */
    protected int rowsTo(String id) {
        return dynamoDb.scan(b -> b.tableName("follows").consistentRead(true).filterExpression("followee_id = :id")
                .expressionAttributeValues(Map.of(":id", fromS(id)))).items().size();
    }

    protected static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
    }
}
