package com.engineeringwithspringboot.dynamodb.attachments;

import static com.engineeringwithspringboot.dynamodb.messages.MessageItems.*;

import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.messages.MessageItems;
import com.engineeringwithspringboot.dynamodb.support.Capacity;
import com.engineeringwithspringboot.dynamodb.support.Read;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;

/**
 * Episode 3 ✅: Query the {@code by-attachments} local secondary index: the same chat partition, sorted by
 * attachment count instead of message id. Read it backwards and stop after k. The index lives next to the
 * table's items and is updated with them, so it can be read strongly consistent; it had to be declared when
 * the table was created.
 */
@Component("lsi")
class LsiQuery implements MostAttached {

    private final DynamoDbClient dynamoDb;

    LsiQuery(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Override
    public Read<List<Message>> top(String chatId, int k) {
        var response = dynamoDb.query(b -> b
                .tableName(TABLE)
                .indexName(BY_ATTACHMENTS)
                .keyConditionExpression("chat_id = :chat")
                .expressionAttributeValues(Map.of(":chat", s(chatId)))
                .scanIndexForward(false)
                .limit(k)
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        return new Read<>(response.items().stream().map(MessageItems::message).toList(),
                response.count(), response.scannedCount(), Capacity.units(response.consumedCapacity()));
    }
}
