package com.engineeringwithspringboot.realtimeupdates.sse;

import com.engineeringwithspringboot.realtimeupdates.RealTimeProperties;
import com.engineeringwithspringboot.realtimeupdates.delivery.Streaming;
import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.MessageStore;
import com.engineeringwithspringboot.realtimeupdates.messages.NewMessage;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Episode 4, broken on purpose. Open a stream and push each new message down it. This is the
 * usual first SSE endpoint, and it works for as long as the connection does.
 *
 * <p>Why it breaks: SSE connections end all the time (timeouts, proxies, phones changing
 * network, deploys). The browser reconnects by itself and sends {@code Last-Event-ID}, but this
 * server ignores it and starts from "now". Whatever was posted while the client was away is gone.
 */
@Component("sse-naive")
class NaiveSse implements Streaming {

    private final MessageStore store;
    private final Fanout fanout;
    private final RealTimeProperties properties;

    NaiveSse(MessageStore store, Fanout fanout, RealTimeProperties properties) {
        this.store = store;
        this.fanout = fanout;
        this.properties = properties;
    }

    @Override
    public Message post(long roomId, NewMessage message) {
        return store.append(roomId, message);
    }

    @Override
    public SseEmitter open(long roomId, long lastEventId /* ignored: that is the bug */, String user) {
        var emitter = Events.open(properties.sseTimeout().toMillis());
        var subscription = fanout.subscribe(roomId, new Fanout.Listener() {
            @Override
            public void onMessage(Message message) {
                Events.send(emitter, message);
            }

            @Override
            public void onEvicted() {
                emitter.complete();
            }
        });
        emitter.onCompletion(subscription::close);
        return emitter;
    }
}
