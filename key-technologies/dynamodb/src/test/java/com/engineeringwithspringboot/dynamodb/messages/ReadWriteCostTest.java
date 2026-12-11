package com.engineeringwithspringboot.dynamodb.messages;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.ItemSize;
import com.engineeringwithspringboot.dynamodb.support.Capacity;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 1: what DynamoDB charges is a function of item size. Each assertion puts the prediction (from
 * {@link ItemSize}) next to what DynamoDB reports in {@code ConsumedCapacity}.
 */
@DynamoDbIntegrationTest
class ReadWriteCostTest {

    @Autowired Map<String, ChatMessages> strategies;

    ChatMessages messages() {
        return strategies.get("uuidv7-key");
    }

    @Test
    void aWriteCostsOneUnitPerKilobyteRoundedUp() {
        var chat = "chat-" + UUID.randomUUID();
        for (int textBytes : new int[] {10, 1_000, 9_000}) {
            var posted = messages().post(chat, "ana", "x".repeat(textBytes), 0);
            int bytes = ItemSize.bytes(MessageItems.item(posted.message()));

            assertThat(Capacity.table(posted.consumed()))
                    .as("write units on the table for a %d-byte item", bytes)
                    .isEqualTo(ItemSize.writeUnits(bytes));
        }
    }

    @Test
    void aStronglyConsistentReadCostsTwiceAnEventualOne() {
        var chat = "chat-" + UUID.randomUUID();
        var message = messages().post(chat, "ana", "x".repeat(9_000), 0).message();
        int bytes = ItemSize.bytes(MessageItems.item(message));

        var eventual = messages().get(chat, message.messageId(), false);
        var strong = messages().get(chat, message.messageId(), true);

        assertThat(eventual.capacity()).as("eventual read units, %d-byte item", bytes)
                .isEqualTo(ItemSize.eventualReadUnits(bytes));
        assertThat(strong.capacity()).as("strong read units").isEqualTo(2 * eventual.capacity());
        assertThat(strong.value()).contains(message);
    }
}
