package com.engineeringwithspringboot.paymentsystem.webhooks;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends due deliveries. A failed attempt is retried after a backoff that doubles from
 * {@code webhooks.delivery.backoff} up to {@code max-backoff}, with equal jitter (between half the ceiling and all of
 * it), until {@code max-attempts}. One instance here: two would pick the same due rows and send them twice, which the
 * stable event ids make harmless to the merchant, but a lease (as system-designs/webhooks claims deliveries) would
 * avoid. (Stripe retries for up to three days in live mode; system-designs/webhooks goes deeper.)
 */
@Component
class Deliverer {

    record Due(long id, String eventId, String payload, int attempts, String url, String secret, String traceparent) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final Sender sender;
    private final InstantSource clock;
    private final WebhooksProperties.Delivery settings;
    private final TraceContexts traces;

    Deliverer(JdbcClient jdbc, TransactionTemplate transactions, Sender sender, InstantSource clock,
              WebhooksProperties properties, TraceContexts traces) {
        this.traces = traces;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.sender = sender;
        this.clock = clock;
        this.settings = properties.delivery();
    }

    @Scheduled(fixedDelayString = "${webhooks.delivery.interval}")
    void run() {
        List<Due> due = transactions.execute(s -> jdbc.sql("""
                SELECT d.id, d.event_id, d.payload, d.attempts, e.url, e.secret, d.traceparent
                FROM deliveries d JOIN endpoints e ON e.id = d.endpoint_id
                WHERE d.status = 'pending' AND d.next_at <= ? ORDER BY d.next_at LIMIT 50""")
                .param(Timestamp.from(clock.instant())).query(Due.class).list());
        due.parallelStream().forEach(d -> traces.continueTrace(d.traceparent(), "deliver " + d.eventId(), () -> {
            attempt(d);
            return null;
        }));
    }

    private void attempt(Due delivery) {
        try {
            sender.send(delivery.url(), delivery.secret(), delivery.eventId(), delivery.payload());
            jdbc.sql("UPDATE deliveries SET status = 'delivered', attempts = attempts + 1, delivered_at = ? WHERE id = ?")
                    .params(Timestamp.from(clock.instant()), delivery.id()).update();
        } catch (RuntimeException e) {
            int attempts = delivery.attempts() + 1;
            var ceiling = settings.backoff().multipliedBy(1L << Math.min(attempts - 1, 20));
            if (ceiling.compareTo(settings.maxBackoff()) > 0) {
                ceiling = settings.maxBackoff();
            }
            var wait = Duration.ofMillis(ThreadLocalRandom.current().nextLong(ceiling.toMillis() / 2, ceiling.toMillis() + 1));
            jdbc.sql("UPDATE deliveries SET status = ?, attempts = ?, next_at = ?, last_error = ? WHERE id = ?")
                    .params(attempts >= settings.maxAttempts() ? "failed" : "pending", attempts,
                            Timestamp.from(clock.instant().plus(wait)), e.toString(), delivery.id())
                    .update();
        }
    }
}
