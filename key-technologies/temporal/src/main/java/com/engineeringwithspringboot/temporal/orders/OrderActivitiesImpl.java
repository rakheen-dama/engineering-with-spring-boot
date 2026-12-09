package com.engineeringwithspringboot.temporal.orders;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Each step leaves a row in {@code order_steps}, so the test can count what really ran. */
@Component
class OrderActivitiesImpl implements OrderActivities {

    private final JdbcClient jdbc;
    private final ObjectProvider<StepHook> hook;

    OrderActivitiesImpl(JdbcClient jdbc, ObjectProvider<StepHook> hook) {
        this.jdbc = jdbc;
        this.hook = hook;
    }

    @Override
    public void charge(String orderId, long amountCents) {
        record(orderId, "charge");
    }

    @Override
    public void reserve(String orderId, String sku) {
        record(orderId, "reserve");
    }

    @Override
    public String ship(String orderId) {
        record(orderId, "ship");
        return "TRACK-" + orderId;
    }

    private void record(String orderId, String step) {
        hook.ifAvailable(h -> h.before(orderId, step));
        jdbc.sql("INSERT INTO order_steps (order_id, step) VALUES (?, ?)").params(orderId, step).update();
    }
}
