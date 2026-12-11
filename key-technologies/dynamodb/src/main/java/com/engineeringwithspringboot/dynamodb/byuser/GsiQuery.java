package com.engineeringwithspringboot.dynamodb.byuser;

import static com.engineeringwithspringboot.dynamodb.messages.MessageItems.*;

import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.messages.MessageItems;
import com.engineeringwithspringboot.dynamodb.support.Capacity;
import com.engineeringwithspringboot.dynamodb.support.Read;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;

/**
 * Episode 2 ✅: Query the {@code by-user} global secondary index, a second copy of the messages partitioned by
 * {@code user_id}. It reads only that user's messages. The copy is updated asynchronously, so reads on it are
 * eventually consistent only, and every message write is also charged to the index.
 */
@Component("gsi-query")
class GsiQuery implements SentMessages {

    private final DynamoDbClient dynamoDb;

    GsiQuery(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Override
    public Read<List<Message>> sentBy(String userId) {
        var found = new ArrayList<Message>();
        int scanned = 0;
        double capacity = 0;
        for (var page : dynamoDb.queryPaginator(b -> b
                .tableName(TABLE)
                .indexName(BY_USER)
                .keyConditionExpression("user_id = :user")
                .expressionAttributeValues(Map.of(":user", s(userId)))
                .scanIndexForward(false)
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL))) {
            page.items().stream().map(MessageItems::message).forEach(found::add);
            scanned += page.scannedCount();
            capacity += Capacity.units(page.consumedCapacity());
        }
        return new Read<>(found, found.size(), scanned, capacity);
    }
}
