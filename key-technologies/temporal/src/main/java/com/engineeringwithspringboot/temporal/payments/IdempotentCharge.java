package com.engineeringwithspringboot.temporal.payments;

import io.temporal.activity.Activity;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Uses a key that every attempt of this activity shares (workflow id + activity id) and lets the
 * database refuse the second insert. A real payment provider takes the same key as a header.
 */
@Component
class IdempotentCharge implements Charge {

    private final JdbcClient jdbc;
    private final ObjectProvider<ChargeHook> hook;

    IdempotentCharge(JdbcClient jdbc, ObjectProvider<ChargeHook> hook) {
        this.jdbc = jdbc;
        this.hook = hook;
    }

    @Override
    public void charge(String orderId, long amountCents) {
        var info = Activity.getExecutionContext().getInfo();
        var key = info.getWorkflowId() + "/" + info.getActivityId();
        jdbc.sql("""
                        INSERT INTO payments (order_id, amount_cents, idempotency_key) VALUES (?, ?, ?)
                        ON CONFLICT (idempotency_key) DO NOTHING""")
                .params(orderId, amountCents, key).update();
        hook.ifAvailable(h -> h.afterCommit(orderId, info.getAttempt()));
    }
}
