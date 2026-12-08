package com.engineeringwithspringboot.realtimeupdates.fanout;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Episodes 3-5: hand the message to the listeners in this JVM, and nobody else. Correct with one
 * instance. With two, a client connected to the other instance never hears about it (episode 6).
 */
@Component
@ConditionalOnProperty(name = "realtime.fanout", havingValue = "in-process", matchIfMissing = true)
class InProcessFanout implements Fanout {

    private final LocalSubscribers local;

    InProcessFanout(LocalSubscribers local) {
        this.local = local;
    }

    @Override
    public void publish(Message message) {
        local.dispatch(message);
    }

    @Override
    public Subscription subscribe(long roomId, Listener listener) {
        return local.add(roomId, listener);
    }
}
