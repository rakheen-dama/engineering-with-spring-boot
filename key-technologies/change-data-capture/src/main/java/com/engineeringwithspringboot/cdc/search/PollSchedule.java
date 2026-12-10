package com.engineeringwithspringboot.cdc.search;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs episode 2's poller every {@code cdc.poll-interval}. Off in tests, which call sync() themselves. */
@Component
@ConditionalOnBooleanProperty("cdc.schedules-enabled")
class PollSchedule {

    private final IndexSync poller;

    PollSchedule(@Qualifier("poll-updated-at") IndexSync poller) {
        this.poller = poller;
    }

    @Scheduled(fixedDelayString = "${cdc.poll-interval}")
    void poll() {
        poller.sync();
    }
}
