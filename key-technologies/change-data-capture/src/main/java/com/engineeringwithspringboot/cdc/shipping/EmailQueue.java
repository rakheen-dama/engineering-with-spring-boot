package com.engineeringwithspringboot.cdc.shipping;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Stand-in for the mail provider: an email handed over is a row in email_queue. Once queued, it goes out. */
@Component
public class EmailQueue {

    private final JdbcClient jdbc;

    EmailQueue(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void shippingEmail(String strategy, long orderId) {
        jdbc.sql("INSERT INTO email_queue (strategy, order_id) VALUES (:strategy, :orderId)")
                .param("strategy", strategy).param("orderId", orderId).update();
    }

    public int sent(String strategy, long orderId) {
        return jdbc.sql("SELECT count(*) FROM email_queue WHERE strategy = :strategy AND order_id = :orderId")
                .param("strategy", strategy).param("orderId", orderId).query(Integer.class).single();
    }
}
