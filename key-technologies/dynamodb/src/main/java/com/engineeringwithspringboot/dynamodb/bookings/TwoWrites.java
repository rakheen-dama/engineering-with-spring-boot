package com.engineeringwithspringboot.dynamodb.bookings;

import static com.engineeringwithspringboot.dynamodb.bookings.BookingItems.*;
import static com.engineeringwithspringboot.dynamodb.bookings.BookingStore.*;

import com.engineeringwithspringboot.dynamodb.support.NotFound;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;

/**
 * Episode 6 ❌: episode 5's conditional seat update, then the booking, then the confirmation: three separate
 * requests. Each is correct on its own. Between them, nothing ties them together: a crash after the seat leaves
 * a seat taken by nobody, and a buyer who books twice loses a seat to the second attempt.
 */
@Component("two-writes")
class TwoWrites implements Bookings {

    private final DynamoDbClient dynamoDb;
    private final BookingHook hook;

    TwoWrites(DynamoDbClient dynamoDb, BookingHook hook) {
        this.dynamoDb = dynamoDb;
        this.hook = hook;
    }

    @Override
    public Outcome book(String eventId, String buyerId) {
        try {
            dynamoDb.updateItem(b -> b.tableName(EVENTS).key(eventKey(eventId))
                    .updateExpression(TAKE_SEAT).conditionExpression(SEAT_LEFT).expressionAttributeValues(SEAT_VALUES)
                    .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD));
        } catch (ConditionalCheckFailedException noSeat) {
            if (noSuchEvent(noSeat.item())) throw new NotFound("event " + eventId);
            return new Outcome.SoldOut();
        }
        hook.afterSeat(eventId, buyerId);

        var code = newCode();
        try {
            dynamoDb.putItem(b -> b.tableName(BOOKINGS).item(booking(eventId, buyerId, code)).conditionExpression(NEW_ITEM));
        } catch (ConditionalCheckFailedException alreadyBooked) {
            return new Outcome.AlreadyBooked();
        }
        dynamoDb.putItem(b -> b.tableName(CONFIRMATIONS).item(confirmation(eventId, buyerId, code)).conditionExpression(NEW_CODE));
        return new Outcome.Booked(code);
    }
}
