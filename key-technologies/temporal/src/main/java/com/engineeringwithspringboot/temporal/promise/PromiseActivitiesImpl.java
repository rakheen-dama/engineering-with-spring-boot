package com.engineeringwithspringboot.temporal.promise;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class PromiseActivitiesImpl implements PromiseActivities {

    private final JdbcClient jdbc;

    PromiseActivitiesImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void apologise(String orderId) {
        record(orderId, "apologise");
    }

    @Override
    public void dispatch(String orderId) {
        record(orderId, "dispatch");
    }

    @Override
    public void confirmDelivered(String orderId) {
        record(orderId, "delivered");
    }

    private void record(String orderId, String step) {
        jdbc.sql("INSERT INTO order_steps (order_id, step) VALUES (?, ?)").params(orderId, step).update();
    }
}
