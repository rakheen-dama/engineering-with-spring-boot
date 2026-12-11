package com.engineeringwithspringboot.dynamodb.views;

import static com.engineeringwithspringboot.dynamodb.views.ViewsSchema.TABLE;

import com.engineeringwithspringboot.dynamodb.support.Capacity;
import com.engineeringwithspringboot.dynamodb.support.Read;
import com.engineeringwithspringboot.dynamodb.views.ViewsSchema.ViewProperties;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;

/**
 * Episode 7 ✅: write sharding. Each view goes to one of N items, {@code sharded/<video>#0} to {@code #N-1},
 * picked at random, so the writes spread over N partition keys that DynamoDB can place on different partitions.
 * The price moves to the read: the count is a BatchGetItem of all N items, summed.
 */
@Component("sharded-counter")
class ShardedCounter implements ViewCounter {

    private final DynamoDbClient dynamoDb;
    private final int shards;

    ShardedCounter(DynamoDbClient dynamoDb, ViewProperties properties) {
        this.dynamoDb = dynamoDb;
        this.shards = properties.shards();
    }

    @Override
    public Counted view(String videoId) {
        var pk = shardKey(videoId, ThreadLocalRandom.current().nextInt(shards));
        var response = dynamoDb.updateItem(b -> b
                .tableName(TABLE)
                .key(Map.of("pk", AttributeValue.fromS(pk)))
                .updateExpression("ADD #views :one")
                .expressionAttributeNames(Map.of("#views", "views"))
                .expressionAttributeValues(Map.of(":one", AttributeValue.fromN("1")))
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        return new Counted(pk, Capacity.units(response.consumedCapacity()));
    }

    private static String shardKey(String videoId, int shard) {
        return "sharded/" + videoId + "#" + shard;
    }

    @Override
    public Read<Long> count(String videoId) {
        List<Map<String, AttributeValue>> keys = IntStream.range(0, shards)
                .mapToObj(i -> Map.of("pk", AttributeValue.fromS(shardKey(videoId, i))))
                .toList();
        Map<String, KeysAndAttributes> pending = Map.of(TABLE, KeysAndAttributes.builder().keys(keys).build());
        long views = 0;
        int items = 0;
        double capacity = 0;
        while (!pending.isEmpty()) {   // BatchGetItem may hand back keys it didn't get to
            var request = pending;
            var response = dynamoDb.batchGetItem(b -> b.requestItems(request).returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
            for (var item : response.responses().getOrDefault(TABLE, List.of())) {
                views += item.containsKey("views") ? Long.parseLong(item.get("views").n()) : 0;
                items++;
            }
            capacity += Capacity.units(response.consumedCapacity());
            pending = response.unprocessedKeys();
        }
        return new Read<>(views, items, items, capacity);
    }
}
