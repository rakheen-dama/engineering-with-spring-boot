package com.engineeringwithspringboot.realtimeupdates.sse;

import com.engineeringwithspringboot.realtimeupdates.RealTimeProperties;
import com.engineeringwithspringboot.realtimeupdates.delivery.SeqCursor;
import com.engineeringwithspringboot.realtimeupdates.delivery.Streaming;
import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.MessageStore;
import com.engineeringwithspringboot.realtimeupdates.messages.NewMessage;
import com.engineeringwithspringboot.realtimeupdates.presence.Presence;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Episode 4. Each event's id is the message's seq, so a reconnecting browser tells us exactly
 * where it stopped ({@code Last-Event-ID}). We subscribe first, then replay everything after that
 * id from Postgres; the {@link SeqCursor} drops duplicates and fills gaps.
 *
 * <p>Why it works: a dropped connection now only delays messages; the stream is a view over a
 * durable log. That is also what makes it safe to end streams on purpose (a timeout every
 * {@code realtime.sse-timeout}, a deploy, a room moving to another server in episode 7).
 *
 * <p>What it costs: one replay query per reconnect, and the log must keep messages for as long
 * as a client may be away.
 */
@Component("sse")
class ResumableSse implements Streaming {

    private final MessageStore store;
    private final Fanout fanout;
    private final Presence presence;
    private final RealTimeProperties properties;

    ResumableSse(MessageStore store, Fanout fanout, Presence presence, RealTimeProperties properties) {
        this.store = store;
        this.fanout = fanout;
        this.presence = presence;
        this.properties = properties;
    }

    @Override
    public Message post(long roomId, NewMessage message) {
        return store.append(roomId, message);
    }

    @Override
    public SseEmitter open(long roomId, long lastEventId, String user) {
        var emitter = Events.open(properties.sseTimeout().toMillis());
        var cursor = new SeqCursor(roomId, lastEventId, store, message -> Events.send(emitter, message));

        var subscription = fanout.subscribe(roomId, new Fanout.Listener() { // 1. subscribe ...
            @Override
            public void onMessage(Message message) {
                cursor.offer(message);
            }

            @Override
            public void onEvicted() {
                emitter.complete(); // the browser reconnects (elsewhere) and resumes
            }
        });
        presence.join(roomId, user);
        emitter.onCompletion(() -> {
            subscription.close();
            presence.leave(roomId, user);
        });

        cursor.catchUp();                                                  // 2. ... then replay what was missed
        return emitter;
    }
}
