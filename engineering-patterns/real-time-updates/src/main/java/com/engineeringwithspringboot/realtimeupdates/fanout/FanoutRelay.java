package com.engineeringwithspringboot.realtimeupdates.fanout;

import com.engineeringwithspringboot.realtimeupdates.messages.MessagePosted;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Publishes a message only after its transaction commits: a client must never be told about a
 * row it cannot read yet. If the process dies between commit and publish, no one is pushed
 * the message; clients still get it with the next message (gap fill) or on reconnect.
 * (Making that hand-off durable is the outbox lesson, in multi-step-processes.)
 */
@Component
class FanoutRelay {

    private final Fanout fanout;

    FanoutRelay(Fanout fanout) {
        this.fanout = fanout;
    }

    @TransactionalEventListener
    void afterCommit(MessagePosted event) {
        fanout.publish(event.message());
    }
}
