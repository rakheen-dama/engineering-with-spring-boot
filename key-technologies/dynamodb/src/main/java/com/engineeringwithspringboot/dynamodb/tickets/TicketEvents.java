package com.engineeringwithspringboot.dynamodb.tickets;

import static com.engineeringwithspringboot.dynamodb.support.Keys.simpleTable;

import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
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

    public void open(String eventId, int seats) {
        dynamoDb.putItem(b -> b.tableName(TABLE).item(Map.of(
                "event_id", AttributeValue.fromS(eventId),
                "seats_left", AttributeValue.fromN(Integer.toString(seats)))));
    }

    public State state(String eventId) {
        var item = dynamoDb.getItem(b -> b.tableName(TABLE).key(key(eventId)).consistentRead(true)).item();
        return new State(Integer.parseInt(item.get("seats_left").n()),
                item.containsKey("buyers") ? Set.copyOf(item.get("buyers").ss()) : Set.of());
    }

    static Map<String, AttributeValue> key(String eventId) {
        return Map.of("event_id", AttributeValue.fromS(eventId));
    }
}
