package com.engineeringwithspringboot.multistep.external;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Fake email provider. Like plain SMTP it has <em>no</em> idempotency key: every
 * call sends. What it does have is a log you can ask ("did order 42's confirmation go out?").
 */
@Component
public class EmailProvider {

    public static final String CONFIRMATION = "CONFIRMATION";

    private final JdbcClient jdbc;
    private final ExternalSystem external;

    public EmailProvider(JdbcClient jdbc, ExternalSystem external) {
        this.jdbc = jdbc;
        this.external = external;
    }

    public void send(long orderId, String kind) {
        external.run(() -> jdbc.sql("insert into emails_sent (order_id, kind) values (:orderId, :kind)")
                .param("orderId", orderId)
                .param("kind", kind)
                .update());
    }

    public boolean wasSent(long orderId, String kind) {
        return jdbc.sql("select exists (select 1 from emails_sent where order_id = :orderId and kind = :kind)")
                .param("orderId", orderId)
                .param("kind", kind)
                .query(Boolean.class)
                .single();
    }
}
