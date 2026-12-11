package com.engineeringwithspringboot.dynamodb.summaries;

import com.engineeringwithspringboot.dynamodb.messages.Message;

/** Test seam: called after the message is in the log. Does nothing in the app; tests make it throw. */
public interface ChatLogHook {

    ChatLogHook NONE = message -> {
    };

    void afterLogWrite(Message message);
}
