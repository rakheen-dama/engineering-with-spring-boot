package com.engineeringwithspringboot.dynamodb.byuser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.messages.ChatMessages;
import com.engineeringwithspringboot.dynamodb.messages.MessageItems;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

/** Episode 2: what a global secondary index costs and what it can't do. */
@DynamoDbIntegrationTest
class GlobalIndexTest {

    @Autowired Map<String, ChatMessages> chats;
    @Autowired DynamoDbClient dynamoDb;

    @Test
    void everyIndexAnItemLandsInChargesItsOwnWrite() {
        var chat = "chat-" + UUID.randomUUID();
        var withAttachments = chats.get("uuidv7-key").post(chat, "ana", "photos", 2).consumed();
        var without = chats.get("uuidv7-key").post(chat, "ana", "no photos", 0).consumed();

        assertThat(withAttachments.table().capacityUnits()).isEqualTo(1.0);
        assertThat(withAttachments.globalSecondaryIndexes().get(MessageItems.BY_USER).capacityUnits()).isEqualTo(1.0);
        assertThat(withAttachments.localSecondaryIndexes().get(MessageItems.BY_ATTACHMENTS).capacityUnits()).isEqualTo(1.0);
        assertThat(withAttachments.capacityUnits()).as("total write units: table + GSI + LSI").isEqualTo(3.0);

        assertThat(without.localSecondaryIndexes())
                .as("an item without the index's sort key attribute is not in the index (a sparse index)")
                .doesNotContainKey(MessageItems.BY_ATTACHMENTS);
        assertThat(without.capacityUnits()).isEqualTo(2.0);
    }

    @Test
    void aStronglyConsistentReadOnAGlobalIndexIsRefused() {
        assertThatThrownBy(() -> dynamoDb.query(b -> b
                .tableName(MessageItems.TABLE)
                .indexName(MessageItems.BY_USER)
                .keyConditionExpression("user_id = :user")
                .expressionAttributeValues(Map.of(":user", AttributeValue.fromS("ana")))
                .consistentRead(true)))
                .isInstanceOf(DynamoDbException.class)
                .hasMessageContaining("Consistent reads are not supported on global secondary indexes");
    }
}
