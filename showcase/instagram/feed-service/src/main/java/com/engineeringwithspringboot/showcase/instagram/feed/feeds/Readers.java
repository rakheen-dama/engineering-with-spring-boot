package com.engineeringwithspringboot.showcase.instagram.feed.feeds;

import static com.engineeringwithspringboot.showcase.instagram.feed.Schema.READERS;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromBool;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;

/** The table {@code readers}: when somebody was last here, and how far down their stored feed can be trusted. */
@Repository
public class Readers {

    /** Without a visit for this long, a feed is no longer kept up to date. */
    private static final Duration ACTIVE_FOR = Duration.ofDays(30);
    /** A page doesn't rely on it up to the last moment: a fan-out may look a moment later than the page, and find them gone. */
    private static final Duration RELIED_ON_FOR = Duration.ofDays(29);
    private static final Duration A_VISIT_IS_NOTED_EVERY = Duration.ofDays(1);
    private static final int A_BATCH = 100;
    private static final int TRIES = 8;

    /**
     * @param lastSeen null: never here
     * @param floor    the stored feed has every post from this id on; older ones may be missing ("": none is)
     * @param building a build was begun and hasn't ended
     * @param revision one more whenever a follow or an unfollow has changed the stored feed
     */
    public record Reader(Instant lastSeen, String floor, boolean building, long revision) {
    }

    private final DynamoDbClient dynamoDb;
    private final InstantSource clock;

    Readers(DynamoDbClient dynamoDb, InstantSource clock) {
        this.dynamoDb = dynamoDb;
        this.clock = clock;
    }

    /** Read consistently. */
    public Reader get(String id) {
        return reader(dynamoDb.getItem(b -> b.tableName(READERS).key(key(id)).consistentRead(true)).item());
    }

    /** Whether new posts are copied to them. */
    public boolean active(Reader reader) {
        return wasHereWithin(ACTIVE_FOR, reader);
    }

    /** Whether a page can rely on what is stored; else it is built anew. */
    public boolean upToDate(Reader reader) {
        return wasHereWithin(RELIED_ON_FOR, reader) && !reader.building();
    }

    private boolean wasHereWithin(Duration time, Reader reader) {
        return reader.lastSeen() != null && reader.lastSeen().isAfter(clock.instant().minus(time));
    }

    /** They are here. Written once a day at most. */
    public void visit(String id, Reader reader) {
        if (reader.lastSeen().isBefore(clock.instant().minus(A_VISIT_IS_NOTED_EVERY))) {
            dynamoDb.updateItem(b -> b.tableName(READERS).key(key(id)).updateExpression("SET last_seen = :now")
                    .expressionAttributeValues(Map.of(":now", now())));
        }
    }

    /** They are here, and their feed has to be built: until {@link #built}, every visit builds it again. */
    public void building(String id) {
        dynamoDb.updateItem(b -> b.tableName(READERS).key(key(id)).updateExpression("SET last_seen = :now, building = :yes")
                .expressionAttributeValues(Map.of(":now", now(), ":yes", fromBool(true))));
    }

    public void built(String id) {
        dynamoDb.updateItem(b -> b.tableName(READERS).key(key(id)).updateExpression("REMOVE building"));
    }

    /** The stored feed may lack posts older than this one. Only ever goes up. */
    public void raiseFloor(String id, String postId) {
        try {
            dynamoDb.updateItem(b -> b.tableName(READERS).key(key(id)).updateExpression("SET complete_from = :id")
                    .conditionExpression("attribute_not_exists(complete_from) OR complete_from < :id")
                    .expressionAttributeValues(Map.of(":id", fromS(postId))));
        } catch (ConditionalCheckFailedException higherAlready) {
            // fine
        }
    }

    /** Their stored feed has changed by a follow or an unfollow. Somebody who was never here has none. */
    public void changed(String id) {
        try {
            dynamoDb.updateItem(b -> b.tableName(READERS).key(key(id)).updateExpression("ADD revision :one")
                    .conditionExpression("attribute_exists(user_id)").expressionAttributeValues(Map.of(":one", fromN("1"))));
        } catch (ConditionalCheckFailedException neverHere) {
            // their feed is built when they come
        }
    }

    /**
     * Those of these people who were here lately. Read consistently: somebody who was marked a moment ago is having their feed built, and
     * counts on every post from then on being copied.
     */
    public List<String> activeOnes(List<String> ids) {
        var active = new ArrayList<String>();
        for (int from = 0; from < ids.size(); from += A_BATCH) {
            var keys = ids.subList(from, Math.min(from + A_BATCH, ids.size())).stream().map(Readers::key).toList();
            var ask = Map.of(READERS, KeysAndAttributes.builder().keys(keys).consistentRead(true).build());
            for (int attempt = 0; !ask.isEmpty(); attempt++) {
                if (attempt == TRIES) {
                    throw SdkClientException.create("some readers could not be read");
                }
                if (attempt > 0) {
                    Entries.pause(attempt);
                }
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
        return new Reader(item.containsKey("last_seen") ? Instant.ofEpochMilli(Long.parseLong(item.get("last_seen").n())) : null,
                item.containsKey("complete_from") ? item.get("complete_from").s() : "", item.containsKey("building"),
                item.containsKey("revision") ? Long.parseLong(item.get("revision").n()) : 0);
    }

    private AttributeValue now() {
        return fromN(Long.toString(clock.millis()));
    }

    private static Map<String, AttributeValue> key(String id) {
        return Map.of("user_id", fromS(id));
    }
}
