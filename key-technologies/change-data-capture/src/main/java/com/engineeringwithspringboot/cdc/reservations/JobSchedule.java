package com.engineeringwithspringboot.cdc.reservations;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs durable-job's runner every {@code cdc.poll-interval}. Off in tests, which call tick() themselves. */
@Component
@ConditionalOnBooleanProperty("cdc.schedules-enabled")
class JobSchedule {

    private final ReservationExpiry jobs;

    JobSchedule(@Qualifier("durable-job") ReservationExpiry jobs) {
        this.jobs = jobs;
    }

    @Scheduled(fixedDelayString = "${cdc.poll-interval}")
    void run() {
        jobs.tick();
    }
}
