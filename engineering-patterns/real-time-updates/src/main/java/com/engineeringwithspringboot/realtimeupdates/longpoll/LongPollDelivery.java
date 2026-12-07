package com.engineeringwithspringboot.realtimeupdates.longpoll;

import com.engineeringwithspringboot.realtimeupdates.RealTimeProperties;
import com.engineeringwithspringboot.realtimeupdates.delivery.LongPolling;
import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.MessageStore;
import com.engineeringwithspringboot.realtimeupdates.messages.NewMessage;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.async.DeferredResult;

/**
 * Episode 3. The same question as polling ("anything after my cursor?"), but if the answer is
 * "no", the server keeps the request open and answers the moment a message commits. After
 * {@code realtime.long-poll-timeout} with nothing new it answers {@code []} and the client asks
 * again.
 *
 * <p>Why it works: no interval to wait out, and a waiting client costs no database reads. Waiting
 * requests hold no thread either: they are parked {@code DeferredResult}s.
 *
 * <p>What it costs: one full HTTP request per delivery, and while the client is between two
 * requests new messages wait for its next one. Every proxy on the way must allow a request to
 * hang for the timeout (25 s here).
 */
@Component("long-poll")
class LongPollDelivery implements LongPolling {

    private final MessageStore store;
    private final Fanout fanout;
    private final RealTimeProperties properties;

    LongPollDelivery(MessageStore store, Fanout fanout, RealTimeProperties properties) {
        this.store = store;
        this.fanout = fanout;
        this.properties = properties;
    }

    @Override
    public Message post(long roomId, NewMessage message) {
        return store.append(roomId, message);
    }

    @Override
    public DeferredResult<List<Message>> await(long roomId, long after) {
        var answer = new DeferredResult<List<Message>>(properties.longPollTimeout().toMillis(), List.of());
        // Subscribe before reading: a message that commits between the two still wakes us.
        var subscription = fanout.subscribe(roomId, new Fanout.Listener() {
            @Override
            public void onMessage(Message message) {
                if (message.seq() > after && !answer.isSetOrExpired()) answer.setResult(store.afterSeq(roomId, after));
            }

            @Override
            public void onEvicted() {
                answer.setResult(List.of()); // shutting down: answer now, the client asks again elsewhere
            }
        });
        answer.onCompletion(subscription::close);

        var waiting = store.afterSeq(roomId, after);
        if (!waiting.isEmpty()) answer.setResult(waiting);
        return answer;
    }
}
