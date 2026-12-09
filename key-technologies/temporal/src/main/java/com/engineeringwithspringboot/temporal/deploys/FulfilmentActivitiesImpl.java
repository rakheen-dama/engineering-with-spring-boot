package com.engineeringwithspringboot.temporal.deploys;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class FulfilmentActivitiesImpl implements FulfilmentActivities {

    private final JdbcClient jdbc;

    FulfilmentActivitiesImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void fraudCheck(String orderId) {
        record(orderId, "fraud-check");
    }

    @Override
    public void reserve(String orderId) {
        record(orderId, "reserve");
    }

    @Override
    public void send(String orderId) {
        record(orderId, "send");
    }

    private void record(String orderId, String step) {
        jdbc.sql("INSERT INTO order_steps (order_id, step) VALUES (?, ?)").params(orderId, step).update();
    }
}
