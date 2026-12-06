package com.engineeringwithspringboot.multistep.choreography;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Events waiting to be published. Written inside the caller's transaction. */
@Component
public class Outbox {

    private final JdbcClient jdbc;

    public Outbox(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void add(OrderEvent event) {
        jdbc.sql("insert into outbox (event_id, order_id, type) values (:eventId, :orderId, :type)")
                .param("eventId", event.eventId())
                .param("orderId", event.orderId())
                .param("type", event.type().name())
                .update();
    }
}
