package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Readiness' {@code changeStreamStart} part: not ready until Kafka Connect has saved its first position, because a
 * connector that dies before that snapshots again, and the changes made in between are lost to the history. Once that
 * has happened it is UP for good, whatever becomes of Connect.
 */
@Component("changeStreamStartHealthIndicator")
class ChangeStreamStart implements HealthIndicator {

    private final ChangeStream stream;
    private final boolean ours;

    ChangeStreamStart(ChangeStream stream, PaymentsProperties properties) {
        this.stream = stream;
        this.ours = properties.changeStream().registerConnector();
    }

    @Override
    public Health health() {
        return !ours || stream.started() ? Health.up().build()
                : Health.outOfService().withDetail("waiting for", "the change stream's first saved position").build();
    }
}
