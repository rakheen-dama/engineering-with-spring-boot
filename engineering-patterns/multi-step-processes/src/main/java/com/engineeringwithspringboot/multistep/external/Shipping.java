package com.engineeringwithspringboot.multistep.external;

import com.engineeringwithspringboot.multistep.support.FailureInjector;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Fake courier API. Buying a label takes an optional idempotency key. */
@Component
public class Shipping {

    private final JdbcClient jdbc;
    private final ExternalSystem external;
    private final FailureInjector failures;

    public Shipping(JdbcClient jdbc, ExternalSystem external, FailureInjector failures) {
        this.jdbc = jdbc;
        this.external = external;
        this.failures = failures;
    }

    public void createLabel(long orderId, @Nullable String idempotencyKey) {
        if (failures.shippingRefuses(orderId)) {
            throw new PermanentFailure("courier refused order " + orderId);
        }
        if (failures.shippingIsDown(orderId)) {
            throw new TransientFailure("courier API unavailable");
        }
        external.run(() -> jdbc.sql("""
                        insert into shipping_labels (order_id, idempotency_key) values (:orderId, :key)
                        on conflict (idempotency_key) do nothing
                        """)
                .param("orderId", orderId)
                .param("key", idempotencyKey)
                .update());
    }

    /** Cancels the order's labels. Safe to repeat. */
    public void voidLabels(long orderId) {
        external.run(() -> jdbc.sql("update shipping_labels set voided_at = now() where order_id = :orderId and voided_at is null")
                .param("orderId", orderId)
                .update());
    }
}
