package com.engineeringwithspringboot.dynamodb.views;

import static com.engineeringwithspringboot.dynamodb.views.ViewsSchema.TABLE;

import com.engineeringwithspringboot.dynamodb.support.Capacity;
import com.engineeringwithspringboot.dynamodb.support.Read;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;

/**
 * Episode 7 ❌: one item per video, {@code ADD views :one}. Atomic and correct. But one item lives in one
 * partition, a partition takes at most 1,000 write units a second, and every view costs at least one (writes
 * round up to 1 KB). Past 1,000 views a second this video is throttled, however big the table is.
 */
@Component("single-counter")
class SingleCounter implements ViewCounter {

    private final DynamoDbClient dynamoDb;

    SingleCounter(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Override
    public Counted view(String videoId) {
        var pk = "single/" + videoId;
        var response = dynamoDb.updateItem(b -> b
                .tableName(TABLE)
                .key(Map.of("pk", AttributeValue.fromS(pk)))
                .updateExpression("ADD #views :one")
                .expressionAttributeNames(Map.of("#views", "views"))
                .expressionAttributeValues(Map.of(":one", AttributeValue.fromN("1")))
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        return new Counted(pk, Capacity.units(response.consumedCapacity()));
    }

    @Override
    public Read<Long> count(String videoId) {
        var response = dynamoDb.getItem(b -> b
                .tableName(TABLE)
                .key(Map.of("pk", AttributeValue.fromS("single/" + videoId)))
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        var views = response.hasItem() && response.item().containsKey("views")
                ? Long.parseLong(response.item().get("views").n()) : 0L;
        return new Read<>(views, 1, 1, Capacity.units(response.consumedCapacity()));
    }
}
