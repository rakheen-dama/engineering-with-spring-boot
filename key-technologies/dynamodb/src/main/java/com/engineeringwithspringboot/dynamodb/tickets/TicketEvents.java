package com.engineeringwithspringboot.dynamodb.tickets;

import static com.engineeringwithspringboot.dynamodb.support.Keys.simpleTable;

import com.engineeringwithspringboot.dynamodb.support.NotFound;
import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;

/**
 * The {@code ticket-events} table: one item per event holding {@code seats_left} and the {@code buyers} who
 * got a seat (a string set). Opening an event and reading its state back are the same for every strategy.
 */
@Component
public class TicketEvents {

    static final String TABLE = "ticket-events";

    public record State(int seatsLeft, Set<String> buyers) {
    }

    private final DynamoDbClient dynamoDb;

    TicketEvents(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Bean
    static CreateTableRequest ticketEventsTable() {
        return simpleTable(TABLE, "event_id");
    }

    /** False if the event is already open: a second PutItem would reset {@code seats_left} and keep the buyers. */
    public boolean open(String eventId, int seats) {
        try {
            dynamoDb.putItem(b -> b.tableName(TABLE).item(Map.of(
                            "event_id", AttributeValue.fromS(eventId),
                            "seats_left", AttributeValue.fromN(Integer.toString(seats))))
                    .conditionExpression("attribute_not_exists(event_id)"));
            return true;
        } catch (ConditionalCheckFailedException alreadyOpen) {
            return false;
        }
    }

    public State state(String eventId) {
        var item = dynamoDb.getItem(b -> b.tableName(TABLE).key(key(eventId)).consistentRead(true)).item();
        if (item == null || item.isEmpty()) throw new NotFound("event " + eventId);
        return new State(Integer.parseInt(item.get("seats_left").n()),
                item.containsKey("buyers") ? Set.copyOf(item.get("buyers").ss()) : Set.of());
    }

    static Map<String, AttributeValue> key(String eventId) {
        return Map.of("event_id", AttributeValue.fromS(eventId));
    }
}
