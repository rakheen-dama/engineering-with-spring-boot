package com.engineeringwithspringboot.showcase.instagram.post.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/** The service with everything it needs: real DynamoDB, SQS, Redis and storage, one of each for all tests. Each test acts for people of its own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=post-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false", "LOG_FORMAT=", "MAX_VIDEO_SIZE=200MB", "MAX_VIDEO_LENGTH=90s",
        "POST_REDIS_PASSWORD=" + Redis.PASSWORD, "POST_STORAGE_SECRET=" + StorageServer.SECRET,
        "GATEWAY_TO_POST_TOKEN=" + Api.GATEWAY, "FEED_TO_POST_TOKEN=" + PostTest.FEED, "PROCESSING_TO_POST_TOKEN=" + PostTest.PROCESSING})
public abstract class PostTest {

    public static final String FEED = "test-token-feed-service";
    public static final String PROCESSING = "test-token-processing";
    /** feed-service creates it. */
    protected static final String QUEUE = Queues.create("feed-fanout");

    @DynamicPropertySource
    static void surroundings(DynamicPropertyRegistry registry) {
        registry.add("DYNAMODB_URL", Dynamo::url);
        registry.add("SQS_URL", Queues::url);
        registry.add("REDIS_NODES", () -> Redis.nodes(Redis.shared()));
        registry.add("STORAGE_URL", StorageServer::url);
        registry.add("UPLOAD_BASE_URL", StorageServer::door);
        registry.add("MEDIA_BASE_URL", StorageServer::edge);
    }

    @LocalServerPort
    protected int port;
    @Autowired
    protected DynamoDbClient dynamoDb;
    protected Api api;
    protected Person ben;

    @BeforeEach
    void connect() {
        api = new Api(port);
        await("its tables").atMost(Duration.ofSeconds(30)).until(() -> api.get("ana", "/api/drafts").status() == 200);
        ben = somebody();
    }

    protected Person somebody() {
        var bytes = new byte[5];
        ThreadLocalRandom.current().nextBytes(bytes);
        return new Person("p" + HexFormat.of().formatHex(bytes), api);
    }

    protected Map<String, AttributeValue> row(String draft) {
        return dynamoDb.getItem(b -> b.tableName("drafts").key(Dynamo.row("draft_id", draft)).consistentRead(true)).item();
    }

    protected String status(String draft) {
        var row = row(draft);
        return row.isEmpty() ? "gone" : row.get("draft_status").s();
    }

    /** Ids of the posts this person has, as the table has them. */
    protected List<String> posts(Person author) {
        return Dynamo.rows(dynamoDb, "posts").stream().filter(row -> row.get("author_id").s().equals(author.id())).map(row -> row.get("post_id").s())
                .toList();
    }

    protected static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        if (status == 503) {
            assertThat(reply.headers().firstValue("Retry-After")).contains("1");
        }
    }

    protected static void isInvalid(Api.Reply reply, String field) {
        isProblem(reply, 400, "invalid-request");
        assertThat(reply.body().at("/errors/0/field").asString()).as("%s", reply.body()).isEqualTo(field);
    }
}
