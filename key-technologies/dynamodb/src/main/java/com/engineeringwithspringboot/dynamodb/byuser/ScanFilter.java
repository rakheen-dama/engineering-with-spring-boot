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
 * Episode 2 ❌: Scan the table with a filter. It returns the right messages, and reads every item in the
 * table to find them: the filter runs after the read, so it shrinks the response, not the bill. Each page
 * stops at 1 MB read, so the scan is a loop over pages.
 */
@Component("scan-filter")
class ScanFilter implements SentMessages {

    private final DynamoDbClient dynamoDb;

    ScanFilter(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Override
    public Read<List<Message>> sentBy(String userId) {
        var found = new ArrayList<Message>();
        int scanned = 0;
        double capacity = 0;
        for (var page : dynamoDb.scanPaginator(b -> b
                .tableName(TABLE)
                .filterExpression("user_id = :user")
                .expressionAttributeValues(Map.of(":user", s(userId)))
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL))) {
            page.items().stream().map(MessageItems::message).forEach(found::add);
            scanned += page.scannedCount();
            capacity += Capacity.units(page.consumedCapacity());
        }
        return new Read<>(found, found.size(), scanned, capacity);
    }
}
