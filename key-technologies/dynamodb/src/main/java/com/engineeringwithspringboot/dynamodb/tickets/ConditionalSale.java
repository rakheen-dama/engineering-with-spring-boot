package com.engineeringwithspringboot.dynamodb.tickets;

import static com.engineeringwithspringboot.dynamodb.tickets.TicketEvents.TABLE;
import static com.engineeringwithspringboot.dynamodb.tickets.TicketEvents.key;

import com.engineeringwithspringboot.dynamodb.support.NotFound;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;

/**
 * Episode 5 ✅: one UpdateItem that checks and changes in the same step. DynamoDB evaluates the condition
 * against the item as it is when the write is applied, and applies writes to one item one at a time, so
 * there's no gap between the check and the write. A failed condition is an answer, not an error.
 */
@Component("conditional")
class ConditionalSale implements TicketSales {

    private final DynamoDbClient dynamoDb;

    ConditionalSale(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    @Override
    public boolean buy(String eventId, String buyerId) {
        try {
            dynamoDb.updateItem(b -> b
                    .tableName(TABLE)
                    .key(key(eventId))
                    .updateExpression("SET seats_left = seats_left - :one ADD buyers :buyer")
                    .conditionExpression("seats_left > :zero AND NOT contains(buyers, :buyerId)")
                    .expressionAttributeValues(Map.of(
                            ":one", AttributeValue.fromN("1"),
                            ":zero", AttributeValue.fromN("0"),
                            ":buyer", AttributeValue.fromSs(List.of(buyerId)),
                            ":buyerId", AttributeValue.fromS(buyerId)))
                    .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD));
            return true;
        } catch (ConditionalCheckFailedException refused) {
            // ALL_OLD hands back the item the condition saw: none at all means the event was never opened.
            if (!refused.hasItem() || refused.item().isEmpty()) throw new NotFound("event " + eventId);
            return false;   // sold out, or this buyer already has a seat
        }
    }
}
