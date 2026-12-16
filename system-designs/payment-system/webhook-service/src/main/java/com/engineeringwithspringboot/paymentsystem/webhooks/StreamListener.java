package com.engineeringwithspringboot.paymentsystem.webhooks;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.InstantSource;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 9's stream option: every committed status change of a PaymentIntent, read from the change stream, becomes
 * an event and one pending delivery per endpoint of its merchant. Stored first, sent by {@link Deliverer}: an
 * endpoint that is down only delays its deliveries. The event id comes from the change's WAL position, so reading a
 * change twice makes no second delivery. With {@code webhooks.source=in-request} (the ❌ option, with
 * {@code payments.notifications=in-request}) there is no consumer: payment-service's call is the only way out.
 */
@Component
@ConditionalOnProperty(name = "webhooks.source", havingValue = "stream", matchIfMissing = true)
class StreamListener {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Endpoints endpoints;
    private final InstantSource clock;

    StreamListener(JdbcClient jdbc, JsonMapper json, Endpoints endpoints, InstantSource clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.endpoints = endpoints;
        this.clock = clock;
    }

    @KafkaListener(topics = "${webhooks.topic}", groupId = "${webhooks.group}")
    @Transactional
    void onChange(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            return;
        }
        var change = json.readTree(record.value());
        var after = change.path("after");
        if (after.isMissingNode() || after.isNull()) {
            return;
        }
        var status = Events.text(after, "status");
        var before = change.path("before");
        if (!before.isMissingNode() && !before.isNull() && status.equals(Events.text(before, "status"))) {
            return;                                    // changed, but not its status: nothing to tell
        }
        var type = Events.type(status, Events.text(after, "last_error"));
        if (type == null) {
            return;
        }
        var source = change.path("source");
        var event = Events.of(json, type, after, String.valueOf(source.path("lsn").asLong()),
                Instant.ofEpochMilli(source.path("ts_ms").asLong()));
        for (var endpoint : endpoints.forMerchant(Events.text(after, "merchant_id"))) {
            jdbc.sql("""
                    INSERT INTO deliveries (event_id, endpoint_id, type, payload, status, next_at, traceparent)
                    VALUES (?, ?, ?, ?, 'pending', ?, ?) ON CONFLICT DO NOTHING""")
                    .params(event.id(), endpoint.id(), event.type(), event.payload(), Timestamp.from(clock.instant()),
                            Events.text(after, "traceparent"))
                    .update();
        }
    }
}
