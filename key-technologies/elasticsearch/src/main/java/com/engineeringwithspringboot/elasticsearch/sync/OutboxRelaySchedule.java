package com.engineeringwithspringboot.elasticsearch.sync;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the outbox relay in the background. Tests turn it off and call {@code sync()} themselves. */
@Component
@ConditionalOnProperty(name = "bookstore.sync.relay-enabled", havingValue = "true")
class OutboxRelaySchedule {

    private final OutboxExternalVersion relay;

    OutboxRelaySchedule(OutboxExternalVersion relay) {
        this.relay = relay;
    }

    @Scheduled(fixedDelayString = "${bookstore.sync.relay-interval}")
    void relay() {
        relay.sync();
    }
}
