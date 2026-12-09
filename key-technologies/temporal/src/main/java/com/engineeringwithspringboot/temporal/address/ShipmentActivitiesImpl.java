package com.engineeringwithspringboot.temporal.address;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class ShipmentActivitiesImpl implements ShipmentActivities {

    private final JdbcClient jdbc;

    ShipmentActivitiesImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void ship(String orderId, String address) {
        jdbc.sql("INSERT INTO shipments (order_id, address) VALUES (?, ?) ON CONFLICT DO NOTHING").params(orderId, address).update();
    }
}
