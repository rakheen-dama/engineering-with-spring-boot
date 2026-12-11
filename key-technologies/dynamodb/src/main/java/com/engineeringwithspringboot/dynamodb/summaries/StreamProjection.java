package com.engineeringwithspringboot.dynamodb.summaries;

import static com.engineeringwithspringboot.dynamodb.summaries.SummariesSchema.LOG;

import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.messages.MessageItems;
import com.engineeringwithspringboot.dynamodb.support.UuidV7;
import java.time.InstantSource;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * Episode 8 ✅: write the message, and only the message. DynamoDB records the new item in the table's stream
 * as part of the write; {@link StreamProjector} reads the stream and updates the summary. There is no second
 * write here to lose.
 */
@Component("stream")
class StreamProjection implements ChatLog {

    private final DynamoDbClient dynamoDb;
    private final ChatLogHook hook;
    private final InstantSource clock;

    StreamProjection(DynamoDbClient dynamoDb, ChatLogHook hook, InstantSource clock) {
        this.dynamoDb = dynamoDb;
        this.hook = hook;
        this.clock = clock;
    }

    @Override
    public String table() {
        return LOG;
    }

    @Override
    public Message post(String chatId, String userId, String text) {
        var message = new Message(chatId, UuidV7.next(clock), userId, text, 0);
        dynamoDb.putItem(b -> b.tableName(LOG).item(MessageItems.item(message)));
        hook.afterLogWrite(message);
        return message;
    }
}
