package com.engineeringwithspringboot.dynamodb.byuser;

import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.support.Read;
import java.util.List;

/** Episode 2: every message a user sent, across all chats. The table's partition key is the chat, not the user. */
public interface SentMessages {

    Read<List<Message>> sentBy(String userId);
}
