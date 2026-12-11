package com.engineeringwithspringboot.dynamodb.attachments;

import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.support.Read;
import java.util.List;

/** Episode 3: the k messages in a chat with the most attachments. The table sorts a chat by message id. */
public interface MostAttached {

    Read<List<Message>> top(String chatId, int k);
}
