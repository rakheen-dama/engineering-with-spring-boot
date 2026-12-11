package com.engineeringwithspringboot.dynamodb.attachments;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.messages.ChatMessages;
import com.engineeringwithspringboot.dynamodb.messages.MessageItems;
import com.engineeringwithspringboot.dynamodb.support.Capacity;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;

/** Episode 3: unlike a GSI, a local secondary index can be read strongly consistent, at twice the price. */
@DynamoDbIntegrationTest
class LocalIndexTest {

    @Autowired Map<String, ChatMessages> chats;
    @Autowired DynamoDbClient dynamoDb;

    @Test
    void aStronglyConsistentReadOnALocalIndexIsAcceptedAtTwiceThePrice() {
        var chat = "chat-" + UUID.randomUUID();
        chats.get("uuidv7-key").post(chat, "ana", "x".repeat(6_000), 5);

        double eventual = readIndex(chat, false);
        double strong = readIndex(chat, true);

        assertThat(eventual).isEqualTo(1.0);   // one ~6 KB item: two 4 KB units, half price
        assertThat(strong).isEqualTo(2 * eventual);
    }

    double readIndex(String chat, boolean consistent) {
        var response = dynamoDb.query(b -> b
                .tableName(MessageItems.TABLE)
                .indexName(MessageItems.BY_ATTACHMENTS)
                .keyConditionExpression("chat_id = :chat")
                .expressionAttributeValues(Map.of(":chat", AttributeValue.fromS(chat)))
                .consistentRead(consistent)
                .returnConsumedCapacity(ReturnConsumedCapacity.TOTAL));
        assertThat(response.count()).isEqualTo(1);
        return Capacity.units(response.consumedCapacity());
    }
}
