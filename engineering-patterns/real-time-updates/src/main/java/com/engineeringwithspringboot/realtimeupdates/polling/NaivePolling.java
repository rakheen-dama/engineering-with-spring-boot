package com.engineeringwithspringboot.realtimeupdates.polling;

import com.engineeringwithspringboot.realtimeupdates.delivery.Polling;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.MessageStore;
import com.engineeringwithspringboot.realtimeupdates.messages.NewMessage;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 1, broken on purpose. The client polls "messages with an id greater than the last one I
 * saw". Looks right, and is right on a single writer.
 *
 * <p>Why it breaks: a {@code bigserial} id is taken when the insert runs, not when it commits.
 * Writer A takes id 1, writer B takes id 2 and commits first; a poll in between sees 2 and moves
 * the cursor past 1. When A commits, no future poll asks for id 1 again. A timestamp cursor has
 * the same hole, for the same reason.
 */
@Component("poll-naive")
class NaivePolling implements Polling {

    private final MessageStore store;

    NaivePolling(MessageStore store) {
        this.store = store;
    }

    @Override
    public Message post(long roomId, NewMessage message) {
        return store.insertWithGlobalId(roomId, message);
    }

    @Override
    public List<Message> fetch(long roomId, long after) {
        return store.afterId(roomId, after);
    }
}
