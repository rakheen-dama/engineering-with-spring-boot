package com.engineeringwithspringboot.digitalwallet.wallet.notify;

import com.engineeringwithspringboot.digitalwallet.wallet.trace.TraceContexts;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 6's fix: write the notice to the outbox, in the transfer's own transaction. It is sent if and only if the
 * transfer commits ({@link OutboxRelay} takes it to Kafka); notification-service being slow or down changes nothing
 * here. The row keeps the request's trace, so the notification shows up in the transfer's trace.
 */
public class OutboxNotifier implements Notifier {

    private final String topic;
    private final JsonMapper json;
    private final TraceContexts traces;

    public OutboxNotifier(String topic, JsonMapper json, TraceContexts traces) {
        this.topic = topic;
        this.json = json;
        this.traces = traces;
    }

    @Override
    public void completed(JdbcClient db, Notice notice) {
        db.sql("INSERT INTO outbox (topic, key, payload, traceparent) VALUES (:topic, :key, :payload, :traceparent)")
                .param("topic", topic).param("key", notice.transactionId().toString())
                .param("payload", json.writeValueAsString(notice)).param("traceparent", traces.current())
                .update();
    }
}
