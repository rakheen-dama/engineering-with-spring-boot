package com.engineeringwithspringboot.showcase.instagram.feed.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromBool;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Entries;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Readers;
import com.engineeringwithspringboot.showcase.instagram.feed.stores.Tables;
import com.engineeringwithspringboot.showcase.instagram.feed.work.Queues;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import tools.jackson.databind.JsonNode;

/** The service in both roles, with a real DynamoDB and real queues; its two neighbours are ours. No trace leaves it, but traces go through it. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=feed-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "TRACING_SAMPLING=0.0", "LOG_FORMAT=", "feed.queues.long-poll=1s",
        "GATEWAY_TO_FEED_TOKEN=test-token-gateway",
        "FEED_TO_POST_TOKEN=" + Neighbours.AT_POST_SERVICE,
        "FEED_TO_FOLLOW_TOKEN=" + Neighbours.AT_FOLLOW_SERVICE})
public abstract class FeedTest {

    protected static final Neighbours NEIGHBOURS = new Neighbours();
    private static final AtomicInteger PEOPLE = new AtomicInteger();

    /** Posts of a test are made from here on, a second apart or as it says. */
    protected final Instant base = Instant.now().minus(Duration.ofHours(2));

    @LocalServerPort
    int port;
    @Autowired
    Tables tables;
    @Autowired
    Queues queues;
    @Autowired
    protected DynamoDbClient dynamoDb;
    @Autowired
    protected SqsClient sqs;
    @Autowired
    protected Entries entries;
    @Autowired
    protected Readers readers;
    protected Api api;

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("DYNAMODB_URL", Stores::dynamoDb);
        registry.add("SQS_URL", Stores::sqs);
        registry.add("FOLLOW_URL", NEIGHBOURS.followService::url);
        registry.add("POST_URL", NEIGHBOURS.postService::url);
    }

    @BeforeEach
    void connect() {
        api = new Api(port);
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(50)).until(() -> tables.there() && queues.there());
    }

    @AfterEach
    void allIsWell() {
        NEIGHBOURS.followService.well();
        NEIGHBOURS.postService.well();
    }

    // ── What is so at the beginning ──

    /** Somebody nobody else uses; the id starts with {@code name}. */
    protected String somebody(String name) {
        var id = name + "-" + PEOPLE.incrementAndGet();
        NEIGHBOURS.person(id);
        return id;
    }

    /** Somebody who was here just now, so that new posts are copied to them, and whose stored feed is empty. */
    protected String reader(String name, String... follows) {
        var id = somebody(name);
        wasHere(id, Instant.now());
        Arrays.stream(follows).forEach(author -> NEIGHBOURS.follow(id, author));
        return id;
    }

    protected void wasHere(String id, Instant when) {
        dynamoDb.updateItem(b -> b.tableName("readers").key(Map.of("user_id", fromS(id))).updateExpression("SET last_seen = :when")
                .expressionAttributeValues(Map.of(":when", fromN(Long.toString(when.toEpochMilli())))));
    }

    protected void isBeingBuilt(String id) {
        dynamoDb.updateItem(b -> b.tableName("readers").key(Map.of("user_id", fromS(id))).updateExpression("SET building = :yes")
                .expressionAttributeValues(Map.of(":yes", fromBool(true))));
    }

    /** A post that post-service has, and nobody was told of. */
    protected PostRef post(String author, int second) {
        return NEIGHBOURS.post(author, base.plusSeconds(second));
    }

    // ── What is so now, read from the tables themselves ──

    /** Post ids in {@code feed-entries}, newest first. */
    protected List<String> stored(String reader) {
        return dynamoDb.queryPaginator(b -> b.tableName("feed-entries").consistentRead(true).keyConditionExpression("user_id = :reader")
                .expressionAttributeValues(Map.of(":reader", fromS(reader))).scanIndexForward(false)).items().stream()
                .map(row -> row.get("post_id").s()).toList();
    }

    protected Map<String, AttributeValue> readerRow(String id) {
        return dynamoDb.getItem(b -> b.tableName("readers").key(Map.of("user_id", fromS(id))).consistentRead(true)).item();
    }

    protected long revision(String id) {
        var row = readerRow(id);
        return row.containsKey("revision") ? Long.parseLong(row.get("revision").n()) : 0;
    }

    protected static List<String> ids(PostRef... posts) {
        return Arrays.stream(posts).map(PostRef::postId).toList();
    }

    protected static List<String> ids(List<PostRef> posts) {
        return posts.stream().map(PostRef::postId).toList();
    }

    // ── Asking ──

    protected JsonNode feed(String reader, String query) {
        var reply = api.get(reader, "/api/feed" + query);
        assertThat(reply.status()).isEqualTo(200);
        assertThat(Contracts.answer("public-api", "feed", reply.body())).isEmpty();
        return reply.body();
    }

    protected JsonNode newest(String reader) {
        var reply = api.get(reader, "/api/feed/newest");
        assertThat(reply.status()).isEqualTo(200);
        assertThat(Contracts.answer("public-api", "newest", reply.body())).isEmpty();
        return reply.body();
    }

    protected static List<String> items(JsonNode page) {
        return page.get("items").valueStream().map(item -> item.has("id") ? item.get("id").asString() : item.get("postId").asString()).toList();
    }

    protected static List<String> facts(JsonNode page) {
        return page.get("facts").valueStream().map(fact -> fact.get("text").asString()).toList();
    }

    protected void send(String queue, String body) {
        send(queue, body, Map.of());
    }

    protected void send(String queue, String body, Map<String, MessageAttributeValue> attributes) {
        var url = sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();
        sqs.sendMessage(b -> b.queueUrl(url).messageBody(body).messageAttributes(attributes));
    }

    protected static String postCreated(PostRef post) {
        return "{\"postId\": \"" + post.postId() + "\", \"authorId\": \"" + post.authorId() + "\"}";
    }

    protected static <T> void eventually(String what, Supplier<T> actual, T expected) {
        await().alias(what).atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(50))
                .untilAsserted(() -> assertThat(actual.get()).as(what).isEqualTo(expected));
    }
}
