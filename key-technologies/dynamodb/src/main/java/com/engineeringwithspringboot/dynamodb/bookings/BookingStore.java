package com.engineeringwithspringboot.dynamodb.bookings;

import static com.engineeringwithspringboot.dynamodb.support.Keys.compositeTable;
import static com.engineeringwithspringboot.dynamodb.support.Keys.simpleTable;

import com.engineeringwithspringboot.dynamodb.support.Capacity;
import com.engineeringwithspringboot.dynamodb.support.NotFound;
import com.engineeringwithspringboot.dynamodb.support.Read;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;
import software.amazon.awssdk.services.dynamodb.model.Select;

/**
 * Episode 6's three tables and the reads every strategy shares. The confirmation code is the key of its own
 * item, not an attribute behind a GSI: the confirmation page reads it right after booking, so it needs a
 * strongly consistent read, and a GSI can't give one.
 */
@Component
public class BookingStore {

    static final String EVENTS = "booking-events";
    static final String BOOKINGS = "bookings";
    static final String CONFIRMATIONS = "confirmations";

    public record Confirmation(String code, String eventId, String buyerId) {
    }

    private final DynamoDbClient dynamoDb;

    BookingStore(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Bean
    static CreateTableRequest bookingEventsTable() {
        return simpleTable(EVENTS, "event_id");
    }

    /** One booking per buyer per event: the key makes a second one a conditional-write failure. */
    @Bean
    static CreateTableRequest bookingsTable() {
        return compositeTable(BOOKINGS, "event_id", "buyer_id");
    }

    @Bean
    static CreateTableRequest confirmationsTable() {
        return simpleTable(CONFIRMATIONS, "code");
    }

    @Bean
    static BookingHook bookingHook() {
        return BookingHook.NONE;
    }

    /** False if the event is already open: a second PutItem would reset {@code seats_left} and keep the bookings. */
    public boolean open(String eventId, int seats) {
        try {
            dynamoDb.putItem(b -> b.tableName(EVENTS).item(Map.of(
                            "event_id", s(eventId), "seats_left", AttributeValue.fromN(Integer.toString(seats))))
                    .conditionExpression("attribute_not_exists(event_id)"));
            return true;
        } catch (ConditionalCheckFailedException alreadyOpen) {
            return false;
        }
    }

    public int seatsLeft(String eventId) {
        var item = dynamoDb.getItem(b -> b.tableName(EVENTS).key(Map.of("event_id", s(eventId))).consistentRead(true)).item();
        if (item == null || item.isEmpty()) throw new NotFound("event " + eventId);
        return Integer.parseInt(item.get("seats_left").n());
    }

    public int bookings(String eventId) {
        return dynamoDb.query(b -> b
                .tableName(BOOKINGS)
                .keyConditionExpression("event_id = :event")
                .expressionAttributeValues(Map.of(":event", s(eventId)))
                .consistentRead(true)
                .select(Select.COUNT)).count();
    }

    /** GetItem by the code. {@code consistent} costs twice the read units and sees every write before it. */
    public Read<Optional<Confirmation>> confirmation(String code, boolean consistent) {
        var response = dynamoDb.getItem(b -> b
                .tableName(CONFIRMATIONS)
                .key(Map.of("code", s(code)))
                .consistentRead(consistent)
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        var found = response.hasItem() && !response.item().isEmpty();
        var item = response.item();
        return new Read<>(found ? Optional.of(new Confirmation(code, item.get("event_id").s(), item.get("buyer_id").s()))
                : Optional.empty(), found ? 1 : 0, found ? 1 : 0, Capacity.units(response.consumedCapacity()));
    }

    static AttributeValue s(String value) {
        return AttributeValue.fromS(value);
    }
}
