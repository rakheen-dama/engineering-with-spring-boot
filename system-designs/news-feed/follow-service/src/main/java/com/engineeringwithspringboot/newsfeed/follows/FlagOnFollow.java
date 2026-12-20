package com.engineeringwithspringboot.newsfeed.follows;

import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromBool;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * Episode 7b's ❌ option, the one the source describes: a flag on the follow says "not copied to the feed". It is right
 * for whoever follows a celebrity. But everybody who followed before the account became one has a follow without the
 * flag, and correcting those is a write per follower, the very cost the flag was meant to avoid.
 */
class FlagOnFollow implements CelebrityFlag {

    private final DynamoDbClient dynamoDb;

    FlagOnFollow(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Override
    public Map<String, AttributeValue> onNewFollow(BooleanSupplier followeeIsCelebrity) {
        return followeeIsCelebrity.getAsBoolean() ? Map.of("fetch_on_read", fromBool(true)) : Map.of();
    }

    @Override
    public List<String> followedBy(String userId) {
        return dynamoDb.queryPaginator(b -> b.tableName(Schema.FOLLOWS).keyConditionExpression("follower_id = :user")
                        .filterExpression("fetch_on_read = :yes")
                        .expressionAttributeValues(Map.of(":user", fromS(userId), ":yes", fromBool(true))))
                .items().stream().map(i -> i.get("followee_id").s()).toList();
    }
}
