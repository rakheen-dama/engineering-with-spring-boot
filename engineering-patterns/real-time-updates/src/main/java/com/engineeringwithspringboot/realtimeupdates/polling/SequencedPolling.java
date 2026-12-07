package com.engineeringwithspringboot.realtimeupdates.polling;

import com.engineeringwithspringboot.realtimeupdates.delivery.Polling;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.MessageStore;
import com.engineeringwithspringboot.realtimeupdates.messages.NewMessage;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 2. Same polling loop, but the cursor is the room's own sequence, handed out under the
 * room's row lock ({@link MessageStore#append}). Seq n only becomes visible after everything
 * before it, so "after my cursor" never skips a message.
 *
 * <p>What it costs: correct, but not real-time. A message waits up to one poll interval, and
 * every connected client hits the database once per interval even when nothing happens.
 */
@Component("poll")
class SequencedPolling implements Polling {

    private final MessageStore store;

    SequencedPolling(MessageStore store) {
        this.store = store;
    }

    @Override
    public Message post(long roomId, NewMessage message) {
        return store.append(roomId, message);
    }

    @Override
    public List<Message> fetch(long roomId, long after) {
        return store.afterSeq(roomId, after);
    }
}
