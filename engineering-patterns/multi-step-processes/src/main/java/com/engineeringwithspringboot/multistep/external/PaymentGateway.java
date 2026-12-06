package com.engineeringwithspringboot.multistep.external;

import com.engineeringwithspringboot.multistep.support.FailureInjector;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Fake card processor. Like real ones (Stripe's {@code Idempotency-Key} header), it
 * accepts an optional idempotency key: a repeat call with the same key returns the
 * first result instead of moving money again. Without a key, every call charges.
 */
@Component
public class PaymentGateway {

    private final JdbcClient jdbc;
    private final ExternalSystem external;
    private final FailureInjector failures;

    public PaymentGateway(JdbcClient jdbc, ExternalSystem external, FailureInjector failures) {
        this.jdbc = jdbc;
        this.external = external;
        this.failures = failures;
    }

    public long charge(long orderId, long amountCents, @Nullable String idempotencyKey) {
        return external.call(() -> record("gateway_charges", orderId, amountCents, idempotencyKey));
    }

    public long refund(long orderId, long amountCents, @Nullable String idempotencyKey) {
        if (failures.refundFails(orderId)) {
            throw new TransientFailure("payment gateway timed out refunding order " + orderId);
        }
        return external.call(() -> record("gateway_refunds", orderId, amountCents, idempotencyKey));
    }

    private long record(String table, long orderId, long amountCents, @Nullable String key) {
        // Insert; if the key was used before, insert nothing and hand back the original row.
        var inserted = jdbc.sql("""
                        insert into %s (order_id, amount_cents, idempotency_key)
                        values (:orderId, :amount, :key)
                        on conflict (idempotency_key) do nothing
                        returning id
                        """.formatted(table))
                .param("orderId", orderId)
                .param("amount", amountCents)
                .param("key", key)
                .query(Long.class)
                .optional();
        return inserted.orElseGet(() -> jdbc.sql("select id from %s where idempotency_key = :key".formatted(table))
                .param("key", key)
                .query(Long.class)
                .single());
    }
}
