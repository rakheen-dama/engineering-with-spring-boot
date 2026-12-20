package com.engineeringwithspringboot.newsfeed.feed.store;

import static com.engineeringwithspringboot.newsfeed.feed.Schema.READERS;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromBool;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;

/** What is known about each reader: when they were last here, and from which post on their stored feed is complete. */
@Repository
public class Readers {

    private static final int MOST_PER_BATCH_GET = 100;

    /**
     * {@code floor}: the stored feed has every post from this id on; older ones may be missing ("": none is).
     * {@code building}: a rebuild was started and has not finished.
     */
    public record Reader(Instant lastSeen, String floor, boolean building) {

        static final Reader UNKNOWN = new Reader(null, "", false);
    }

    private final DynamoDbClient dynamoDb;
    private final InstantSource clock;
    private final Duration activeFor;

    Readers(DynamoDbClient dynamoDb, InstantSource clock, FeedProperties properties) {
        this.dynamoDb = dynamoDb;
        this.clock = clock;
        this.activeFor = properties.activeFor();
    }

    public Reader get(String userId) {
        return reader(dynamoDb.getItem(b -> b.tableName(READERS).key(key(userId)).consistentRead(true)).item());
    }

    public boolean active(Reader reader) {
        return reader.lastSeen() != null && reader.lastSeen().isAfter(clock.instant().minus(activeFor));
    }

    /** Seen now. From here on new posts are copied to this reader's feed. */
    public void seen(String userId) {
        dynamoDb.updateItem(b -> b.tableName(READERS).key(key(userId)).updateExpression("SET last_seen = :now")
                .expressionAttributeValues(Map.of(":now", now())));
    }

    /** Seen now, and the feed has to be built: until {@link #built}, any read builds it again. */
    public void building(String userId) {
        dynamoDb.updateItem(b -> b.tableName(READERS).key(key(userId))
                .updateExpression("SET last_seen = :now, building = :yes")
                .expressionAttributeValues(Map.of(":now", now(), ":yes", fromBool(true))));
    }

    public void built(String userId) {
        dynamoDb.updateItem(b -> b.tableName(READERS).key(key(userId)).updateExpression("REMOVE building"));
    }

    /** The stored feed may lack posts older than {@code postId}. The floor only goes up. */
    public void raiseFloor(String userId, String postId) {
        try {
            dynamoDb.updateItem(b -> b.tableName(READERS).key(key(userId)).updateExpression("SET complete_from = :id")
                    .conditionExpression("attribute_not_exists(complete_from) OR complete_from < :id")
                    .expressionAttributeValues(Map.of(":id", fromS(postId))));
        } catch (ConditionalCheckFailedException higherAlready) {
            // fine
        }
    }

    /**
     * Those of {@code userIds} who were here lately. Read consistently: somebody who was marked as active a moment ago
     * is having their feed built, and counts on every post from then on being copied. A read unit each, a fifth of the
     * price of the write unit that an entry for somebody who is away would cost.
     */
    public List<String> activeOnes(List<String> userIds) {
        var active = new ArrayList<String>();
        for (int from = 0; from < userIds.size(); from += MOST_PER_BATCH_GET) {
            var keys = userIds.subList(from, Math.min(from + MOST_PER_BATCH_GET, userIds.size())).stream()
                    .map(Readers::key).toList();
            var ask = Map.of(READERS, KeysAndAttributes.builder().keys(keys).consistentRead(true).build());
            while (!ask.isEmpty()) {
                var request = ask;
                var answer = dynamoDb.batchGetItem(b -> b.requestItems(request));
                answer.responses().getOrDefault(READERS, List.of()).stream().filter(item -> active(reader(item)))
                        .forEach(item -> active.add(item.get("user_id").s()));
                ask = answer.unprocessedKeys();
            }
        }
        return active;
    }

    private static Reader reader(Map<String, AttributeValue> item) {
        return item.isEmpty() ? Reader.UNKNOWN : new Reader(
                item.containsKey("last_seen") ? Instant.ofEpochMilli(Long.parseLong(item.get("last_seen").n())) : null,
                item.containsKey("complete_from") ? item.get("complete_from").s() : "", item.containsKey("building"));
    }

    private AttributeValue now() {
        return fromN(String.valueOf(clock.millis()));
    }

    private static Map<String, AttributeValue> key(String userId) {
        return Map.of("user_id", fromS(userId));
    }
}
