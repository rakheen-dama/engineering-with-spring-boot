package com.engineeringwithspringboot.dynamodb.tickets;

import static com.engineeringwithspringboot.dynamodb.tickets.TicketEvents.TABLE;
import static com.engineeringwithspringboot.dynamodb.tickets.TicketEvents.key;

import com.engineeringwithspringboot.dynamodb.support.NotFound;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * Episode 5 ❌: read the event, check there's a seat, write the event back with one seat fewer and the buyer
 * added. The read is even strongly consistent; that only promises the latest value at the time of the read.
 * Two buyers who read the same value both write, and the second PutItem replaces the first.
 */
@Component("read-then-put")
class ReadThenPut implements TicketSales {

    private final DynamoDbClient dynamoDb;

    ReadThenPut(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Override
    public boolean buy(String eventId, String buyerId) {
        var event = dynamoDb.getItem(b -> b.tableName(TABLE).key(key(eventId)).consistentRead(true)).item();
        if (event == null || event.isEmpty()) throw new NotFound("event " + eventId);
        int seatsLeft = Integer.parseInt(event.get("seats_left").n());
        if (seatsLeft <= 0) return false;

        var buyers = new HashSet<>(event.containsKey("buyers") ? event.get("buyers").ss() : List.of());
        buyers.add(buyerId);
        var updated = new HashMap<>(event);
        updated.put("seats_left", AttributeValue.fromN(Integer.toString(seatsLeft - 1)));
        updated.put("buyers", AttributeValue.fromSs(List.copyOf(buyers)));
        dynamoDb.putItem(b -> b.tableName(TABLE).item(updated));
        return true;
    }
}
