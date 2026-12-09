package com.engineeringwithspringboot.temporal.payments;

import io.temporal.activity.Activity;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ Takes the money on every attempt. Temporal retries an activity whose result it never heard
 * about, so a charge that committed but timed out is taken twice.
 */
@Component
class NaiveCharge implements Charge {

    private final JdbcClient jdbc;
    private final ObjectProvider<ChargeHook> hook;

    NaiveCharge(JdbcClient jdbc, ObjectProvider<ChargeHook> hook) {
        this.jdbc = jdbc;
        this.hook = hook;
    }

    @Override
    public void charge(String orderId, long amountCents) {
        jdbc.sql("INSERT INTO payments (order_id, amount_cents) VALUES (?, ?)").params(orderId, amountCents).update();
        hook.ifAvailable(h -> h.afterCommit(orderId, Activity.getExecutionContext().getInfo().getAttempt()));
    }
}
