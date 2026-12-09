package com.engineeringwithspringboot.temporal.delivery;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class DeliveryActivitiesImpl implements DeliveryActivities {

    private final JdbcClient jdbc;

    DeliveryActivitiesImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isDelivered(String orderId) {
        return jdbc.sql("SELECT count(*) FROM carrier_deliveries WHERE order_id = ?").param(orderId).query(Integer.class).single() > 0;
    }

    @Override
    public void requestReview(String orderId) {
        jdbc.sql("INSERT INTO order_steps (order_id, step) VALUES (?, 'review')").param(orderId).update();
    }
}
