package com.engineeringwithspringboot.dynamodb.bookings;

import static com.engineeringwithspringboot.dynamodb.bookings.BookingItems.*;
import static com.engineeringwithspringboot.dynamodb.bookings.BookingStore.*;

import com.engineeringwithspringboot.dynamodb.support.NotFound;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/**
 * Episode 6 ✅: the same three writes in one TransactWriteItems. DynamoDB applies all of them or none; if any
 * condition fails it cancels the lot and says which one, in the order the items were sent.
 * <p>
 * The real service also cancels a transaction that collides with another in flight on the same item
 * ({@code TransactionConflict}); that is worth a retry. DynamoDB Local never reports it (see the README).
 */
@Component("transact")
class Transact implements Bookings {

    private static final int ATTEMPTS = 3;

    private final DynamoDbClient dynamoDb;
    private final BookingHook hook;

    Transact(DynamoDbClient dynamoDb, BookingHook hook) {
        this.dynamoDb = dynamoDb;
        this.hook = hook;
    }

    @Override
    public Outcome book(String eventId, String buyerId) {
        var code = newCode();
        var seat = TransactWriteItem.builder().update(u -> u.tableName(EVENTS).key(eventKey(eventId))
                .updateExpression(TAKE_SEAT).conditionExpression(SEAT_LEFT).expressionAttributeValues(SEAT_VALUES)
                .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)).build();
        hook.afterSeat(eventId, buyerId);   // the seat write is only built, not sent: a crash here changes nothing
        var booking = TransactWriteItem.builder().put(p -> p.tableName(BOOKINGS)
                .item(booking(eventId, buyerId, code)).conditionExpression(NEW_ITEM)).build();
        var confirmation = TransactWriteItem.builder().put(p -> p.tableName(CONFIRMATIONS)
                .item(confirmation(eventId, buyerId, code)).conditionExpression(NEW_CODE)).build();

        for (int attempt = 1; ; attempt++) {
            try {
                dynamoDb.transactWriteItems(b -> b.transactItems(seat, booking, confirmation));
                return new Outcome.Booked(code);
            } catch (TransactionCanceledException cancelled) {
                var reasons = cancelled.cancellationReasons();   // one per item: seat, booking, confirmation
                if ("ConditionalCheckFailed".equals(reasons.get(1).code())) return new Outcome.AlreadyBooked();
                if ("ConditionalCheckFailed".equals(reasons.get(0).code())) {
                    if (noSuchEvent(reasons.get(0).item())) throw new NotFound("event " + eventId);
                    return new Outcome.SoldOut();
                }
                boolean conflict = reasons.stream().anyMatch(r -> "TransactionConflict".equals(r.code()));
                if (!conflict || attempt == ATTEMPTS) throw cancelled;
            }
        }
    }
}
