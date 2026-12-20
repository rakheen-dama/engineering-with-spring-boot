package com.engineeringwithspringboot.newsfeed.follows;

import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * Episode 7b's fix: the flag is on the account. Becoming a celebrity is one write, and it holds for every follower,
 * old or new. Few accounts are celebrities, so each instance keeps the list of them in memory and picks out those the
 * reader follows. The list may be {@code follows.celebrity-refresh} old, part of the minute a post may take.
 */
class FlagOnAccount implements CelebrityFlag {

    private final DynamoDbClient dynamoDb;
    private final Duration refresh;
    private Set<String> celebrities = Set.of();
    private long refreshAt = System.nanoTime();

    FlagOnAccount(DynamoDbClient dynamoDb, Duration refresh) {
        this.dynamoDb = dynamoDb;
        this.refresh = refresh;
    }

    @Override
    public Map<String, AttributeValue> onNewFollow(BooleanSupplier followeeIsCelebrity) {
        return Map.of();
    }

    @Override
    public List<String> followedBy(String userId) {
        var known = celebrities();
        if (known.isEmpty()) {
            return List.of();
        }
        return dynamoDb.queryPaginator(b -> b.tableName(Schema.FOLLOWS).keyConditionExpression("follower_id = :user")
                        .expressionAttributeValues(Map.of(":user", fromS(userId))))
                .items().stream().map(i -> i.get("followee_id").s()).filter(known::contains).toList();
    }

    private synchronized Set<String> celebrities() {
        if (System.nanoTime() - refreshAt >= 0) {
            celebrities = dynamoDb.queryPaginator(b -> b.tableName(Schema.ACCOUNTS).indexName(Schema.CELEBRITIES)
                            .keyConditionExpression("celebrity = :yes")
                            .expressionAttributeValues(Map.of(":yes", fromS("yes"))))
                    .items().stream().map(i -> i.get("user_id").s()).collect(Collectors.toUnmodifiableSet());
            refreshAt = System.nanoTime() + refresh.toNanos();
        }
        return celebrities;
    }
}
