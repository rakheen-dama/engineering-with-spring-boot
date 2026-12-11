package com.engineeringwithspringboot.dynamodb.summaries;

import static com.engineeringwithspringboot.dynamodb.summaries.SummariesSchema.LOG_DUAL_WRITE;

import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.messages.MessageItems;
import com.engineeringwithspringboot.dynamodb.support.UuidV7;
import java.time.InstantSource;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * Episode 8 ❌: write the message, then update the summary. Two requests, so a crash between them leaves the
 * summary one message behind, and nothing ever notices.
 */
@Component("dual-write")
class DualWrite implements ChatLog {

    private final DynamoDbClient dynamoDb;
    private final ChatSummaries summaries;
    private final ChatLogHook hook;
    private final InstantSource clock;

    DualWrite(DynamoDbClient dynamoDb, ChatSummaries summaries, ChatLogHook hook, InstantSource clock) {
        this.dynamoDb = dynamoDb;
        this.summaries = summaries;
        this.hook = hook;
        this.clock = clock;
    }

    @Override
    public String table() {
        return LOG_DUAL_WRITE;
    }

    @Override
    public Message post(String chatId, String userId, String text) {
        var message = new Message(chatId, UuidV7.next(clock), userId, text, 0);
        dynamoDb.putItem(b -> b.tableName(LOG_DUAL_WRITE).item(MessageItems.item(message)));
        hook.afterLogWrite(message);
        summaries.add(chatId, message.messageId(), text);
        return message;
    }
}
