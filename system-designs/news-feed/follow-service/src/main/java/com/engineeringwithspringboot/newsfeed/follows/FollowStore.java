package com.engineeringwithspringboot.newsfeed.follows;

import static com.engineeringwithspringboot.newsfeed.follows.Schema.ACCOUNTS;
import static com.engineeringwithspringboot.newsfeed.follows.Schema.BY_FOLLOWEE;
import static com.engineeringwithspringboot.newsfeed.follows.Schema.FOLLOWS;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.newsfeed.follows.trace.TraceContexts;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/** Who follows whom, and how many followers everyone has. */
@Repository
public class FollowStore {

    private static final int ATTEMPTS = 8;

    record Account(String userId, long followers, boolean celebrity) {
    }

    /** {@code next}: pass it as {@code after} to get the page that follows; null if this was the last one. */
    record Page(List<String> userIds, String next) {
    }

    private final DynamoDbClient dynamoDb;
    private final CelebrityFlag flag;
    private final TraceContexts traces;
    private final int threshold;

    FollowStore(DynamoDbClient dynamoDb, CelebrityFlag flag, TraceContexts traces, FollowsProperties properties) {
        this.dynamoDb = dynamoDb;
        this.flag = flag;
        this.traces = traces;
        this.threshold = properties.celebrityThreshold();
    }

    /** The follow and the count change together or not at all. Following twice is following once: false. */
    boolean follow(String follower, String followee) {
        var follow = new HashMap<>(Map.of("follower_id", fromS(follower), "followee_id", fromS(followee)));
        var trace = traces.current();
        if (trace != null) {
            follow.put("traceparent", fromS(trace));
        }
        follow.putAll(flag.onNewFollow(() -> account(followee).celebrity()));
        boolean isNew = save(follow, followee);
        // Also if it isn't: the service may have died after saving this very follow, and before the flag was set.
        var account = account(followee);
        if (account.followers() >= threshold && !account.celebrity()) {
            becomeCelebrity(followee);
        }
        return isNew;
    }

    private boolean save(Map<String, AttributeValue> follow, String followee) {
        for (int attempt = 1; ; attempt++) {
            try {
                dynamoDb.transactWriteItems(t -> t.transactItems(
                        TransactWriteItem.builder().put(p -> p.tableName(FOLLOWS).item(follow)
                                .conditionExpression("attribute_not_exists(follower_id)")).build(),
                        TransactWriteItem.builder().update(u -> u.tableName(ACCOUNTS)
                                .key(Map.of("user_id", fromS(followee))).updateExpression("ADD followers :one")
                                .expressionAttributeValues(Map.of(":one", fromN("1")))).build()));
                return true;
            } catch (TransactionCanceledException e) {
                var reasons = e.cancellationReasons().stream().map(r -> r.code()).toList();
                if ("ConditionalCheckFailed".equals(reasons.getFirst())) {
                    return false;
                }
                if (attempt == ATTEMPTS || !reasons.contains("TransactionConflict")) {
                    throw e;
                }
                pause(attempt);                            // somebody else followed the same account at the same moment
            }
        }
    }

    Account account(String userId) {
        var item = dynamoDb.getItem(b -> b.tableName(ACCOUNTS).key(Map.of("user_id", fromS(userId)))
                .consistentRead(true)).item();
        return item.isEmpty() ? new Account(userId, 0, false)
                : new Account(userId, Long.parseLong(item.get("followers").n()), item.containsKey("celebrity"));
    }

    Page followees(String userId, String after, int limit) {
        var page = dynamoDb.query(b -> b.tableName(FOLLOWS).keyConditionExpression("follower_id = :user")
                .expressionAttributeValues(Map.of(":user", fromS(userId))).limit(limit)
                .exclusiveStartKey(after == null ? null
                        : Map.of("follower_id", fromS(userId), "followee_id", fromS(after))));
        return page(page.items(), "followee_id", page.lastEvaluatedKey());
    }

    Page followers(String userId, String after, int limit) {
        var page = dynamoDb.query(b -> b.tableName(FOLLOWS).indexName(BY_FOLLOWEE)
                .keyConditionExpression("followee_id = :user")
                .expressionAttributeValues(Map.of(":user", fromS(userId))).limit(limit)
                .exclusiveStartKey(after == null ? null
                        : Map.of("followee_id", fromS(userId), "follower_id", fromS(after))));
        return page(page.items(), "follower_id", page.lastEvaluatedKey());
    }

    /** Never taken back: the posts made since were copied to nobody, so they can only be found on the account. */
    private void becomeCelebrity(String userId) {
        dynamoDb.updateItem(b -> b.tableName(ACCOUNTS).key(Map.of("user_id", fromS(userId)))
                .updateExpression("SET celebrity = :yes").expressionAttributeValues(Map.of(":yes", fromS("yes"))));
    }

    private static Page page(List<Map<String, AttributeValue>> items, String attribute, Map<String, AttributeValue> last) {
        return new Page(items.stream().map(i -> i.get(attribute).s()).toList(),
                last.isEmpty() ? null : last.get(attribute).s());
    }

    private static void pause(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(1, 10L << attempt));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
