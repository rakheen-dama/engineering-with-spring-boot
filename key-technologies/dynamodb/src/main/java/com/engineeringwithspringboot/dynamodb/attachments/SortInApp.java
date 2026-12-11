package com.engineeringwithspringboot.dynamodb.attachments;

import static com.engineeringwithspringboot.dynamodb.messages.MessageItems.*;

import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.messages.MessageItems;
import com.engineeringwithspringboot.dynamodb.support.Capacity;
import com.engineeringwithspringboot.dynamodb.support.Read;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;

/**
 * Episode 3 ❌: Query the whole chat and sort in the application. It is a Query, so it stays in one partition,
 * but it reads every message in the chat to keep k of them.
 */
@Component("sort-in-app")
class SortInApp implements MostAttached {

    private final DynamoDbClient dynamoDb;

    SortInApp(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Override
    public Read<List<Message>> top(String chatId, int k) {
        var all = new ArrayList<Message>();
        int scanned = 0;
        double capacity = 0;
        for (var page : dynamoDb.queryPaginator(b -> b
                .tableName(TABLE)
                .keyConditionExpression("chat_id = :chat")
                .expressionAttributeValues(Map.of(":chat", s(chatId)))
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL))) {
            page.items().stream().map(MessageItems::message).forEach(all::add);
            scanned += page.scannedCount();
            capacity += Capacity.units(page.consumedCapacity());
        }
        var top = all.stream()
                .filter(m -> m.attachments() > 0)
                .sorted(Comparator.comparingInt(Message::attachments).reversed())
                .limit(k)
                .toList();
        return new Read<>(top, top.size(), scanned, capacity);
    }
}
