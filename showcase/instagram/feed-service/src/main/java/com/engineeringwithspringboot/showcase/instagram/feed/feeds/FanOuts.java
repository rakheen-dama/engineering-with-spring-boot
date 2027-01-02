package com.engineeringwithspringboot.showcase.instagram.feed.feeds;

import static com.engineeringwithspringboot.showcase.instagram.feed.Schema.FAN_OUTS;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromBool;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import java.time.Duration;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/** The table {@code fan-outs}: how many feeds each post was copied to. Every part puts its own row, so doing it twice doesn't count twice. */
@Repository
public class FanOuts {

    private static final Duration KEPT = Duration.ofDays(7);

    /** What is done of a post's fan-out so far. */
    public record Copies(long copies, int parts, boolean popular) {
    }

    private final DynamoDbClient dynamoDb;
    private final InstantSource clock;

    FanOuts(DynamoDbClient dynamoDb, InstantSource clock) {
        this.dynamoDb = dynamoDb;
        this.clock = clock;
    }

    /** @param followers how many were looked at, and how many of them got a copy */
    public void done(String postId, int part, int followers, int copied) {
        put(postId, part, followers, copied, false);
    }

    /** The author is popular: nobody gets a copy. */
    public void toNobody(String postId) {
        put(postId, 0, 0, 0, true);
    }

    private void put(String postId, int part, int followers, int copied, boolean popular) {
        var row = new HashMap<>(Map.of("post_id", fromS(postId), "part", number(part), "followers", number(followers), "copied", number(copied),
                "at", number(clock.millis()), "expires_at", number(clock.instant().plus(KEPT).getEpochSecond())));
        if (popular) {
            row.put("popular", fromBool(true));
        }
        dynamoDb.putItem(b -> b.tableName(FAN_OUTS).item(row));
    }

    public Copies of(String postId) {
        var rows = dynamoDb.queryPaginator(b -> b.tableName(FAN_OUTS).keyConditionExpression("post_id = :post")
                .expressionAttributeValues(Map.of(":post", fromS(postId)))).items().stream().toList();
        return new Copies(rows.stream().mapToLong(row -> Long.parseLong(row.get("copied").n())).sum(), rows.size(),
                rows.stream().anyMatch(row -> row.containsKey("popular")));
    }

    private static AttributeValue number(long n) {
        return fromN(Long.toString(n));
    }
}
