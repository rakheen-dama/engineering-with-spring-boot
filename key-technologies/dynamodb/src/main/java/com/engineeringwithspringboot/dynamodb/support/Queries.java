package com.engineeringwithspringboot.dynamodb.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;

/** Query helpers that keep the numbers DynamoDB reports. */
public final class Queries {

    /**
     * The first {@code n} items of a Query. One response stops at {@code Limit} items or 1 MB read, whichever comes
     * first, and then hands back a {@code LastEvaluatedKey}; this follows it, asking each time only for the items
     * still missing, until it has {@code n} or the range is exhausted. A result that fits is one request.
     */
    public static Read<List<Map<String, AttributeValue>>> firstN(DynamoDbClient dynamoDb, QueryRequest query, int n) {
        var items = new ArrayList<Map<String, AttributeValue>>();
        int scanned = 0;
        double capacity = 0;
        Map<String, AttributeValue> startKey = null;
        do {
            var request = query.toBuilder()
                    .limit(n - items.size())
                    .exclusiveStartKey(startKey)
                    .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL)
                    .build();
            var response = dynamoDb.query(request);
            items.addAll(response.items());
            scanned += response.scannedCount();
            capacity += Capacity.units(response.consumedCapacity());
            startKey = response.hasLastEvaluatedKey() && !response.lastEvaluatedKey().isEmpty() ? response.lastEvaluatedKey() : null;
        } while (items.size() < n && startKey != null);
        return new Read<>(items, items.size(), scanned, capacity);
    }

    private Queries() {
    }
}
