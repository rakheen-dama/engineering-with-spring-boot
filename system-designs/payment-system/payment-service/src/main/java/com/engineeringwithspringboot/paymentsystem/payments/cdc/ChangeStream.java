package com.engineeringwithspringboot.paymentsystem.payments.cdc;

import com.engineeringwithspringboot.paymentsystem.payments.Http;
import com.engineeringwithspringboot.paymentsystem.payments.PaymentsProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Registers (or updates) payment-service's Debezium connector with Kafka Connect at startup, and waits until it
 * streams. payment-service owns the database, the publication (Flyway V1) and so the slot; Debezium, in Kafka
 * Connect, reads the write-ahead log through that slot and publishes every committed change of
 * {@code payment_intents} and {@code transactions}. Nothing in this service writes to Kafka.
 */
@Component
class ChangeStream implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ChangeStream.class);

    private final PaymentsProperties.Cdc cdc;
    private final JdbcClient jdbc;
    private final RestClient connect;

    ChangeStream(PaymentsProperties properties, JdbcClient jdbc, RestClient.Builder builder) {
        this.cdc = properties.cdc();
        this.jdbc = jdbc;
        this.connect = Http.client(builder, cdc.connectUrl(), Duration.ofSeconds(10));
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!cdc.enabled()) {
            return;
        }
        var started = Instant.now();
        connect.put().uri("/connectors/{name}/config", cdc.connector()).contentType(MediaType.APPLICATION_JSON)
                .body(config()).retrieve().toBodilessEntity();
        awaitStreaming(Duration.ofMinutes(2));
        log.info("connector '{}' streams slot '{}' to {}.public.* ({} ms)", cdc.connector(), cdc.slot(),
                cdc.topicPrefix(), Duration.between(started, Instant.now()).toMillis());
    }

    Map<String, String> config() {
        var c = new LinkedHashMap<String, String>();
        c.put("connector.class", "io.debezium.connector.postgresql.PostgresConnector");
        c.put("plugin.name", "pgoutput");                     // Postgres's built-in logical decoding plugin
        c.put("database.hostname", cdc.databaseHost());       // as Kafka Connect reaches it
        c.put("database.port", String.valueOf(cdc.databasePort()));
        c.put("database.dbname", cdc.databaseName());
        c.put("database.user", cdc.user());                   // payments_cdc: REPLICATION, SELECT, nothing else
        c.put("database.password", cdc.password());
        c.put("topic.prefix", cdc.topicPrefix());
        c.put("slot.name", cdc.slot());                       // Postgres keeps WAL until this slot confirms it
        c.put("publication.name", "payments");
        c.put("publication.autocreate.mode", "disabled");    // created by Flyway, as the tables' owner
        c.put("table.include.list", "public.payment_intents,public.transactions");
        // Every change of one payment under one key, the intent's id: one partition each, so in order.
        c.put("message.key.columns", "public.payment_intents:id;public.transactions:payment_intent_id");
        c.put("topic.creation.default.partitions", String.valueOf(cdc.partitions()));
        c.put("topic.creation.default.replication.factor", "1");
        c.put("poll.interval.ms", "50");                      // default 500 ms: most of the lag (change-data-capture)
        // Kafka Connect saves a source position only along with a record. A snapshot of empty tables makes none, so
        // without heartbeats a connector killed before the first change has nothing saved, and its replacement
        // snapshots again: the changes made meanwhile reach the stream only as their final state. A heartbeat is a
        // record (on __debezium-heartbeat.<prefix>), so the position is saved within one interval.
        c.put("heartbeat.interval.ms", String.valueOf(cdc.heartbeat().toMillis()));
        // A heartbeat alone confirms no position while this database is quiet and others on the server write: the
        // connector also needs a change of its own here (V2__cdc_heartbeat.sql).
        c.put("heartbeat.action.query", "UPDATE cdc_heartbeat SET at = now() WHERE id = 1");
        c.put("key.converter", "org.apache.kafka.connect.json.JsonConverter");
        c.put("key.converter.schemas.enable", "false");
        c.put("value.converter", "org.apache.kafka.connect.json.JsonConverter");
        c.put("value.converter.schemas.enable", "false");
        return c;
    }

    /**
     * Running, the slot active (Debezium finished its snapshot and reads the WAL), and a position saved in Connect's
     * offsets topic: from then on a restarted connector resumes where it was instead of snapshotting again.
     */
    private void awaitStreaming(Duration timeout) {
        var deadline = Instant.now().plus(timeout);
        String last = "not registered";
        while (Instant.now().isBefore(deadline)) {
            try {
                var status = connect.get().uri("/connectors/{name}/status", cdc.connector()).retrieve().body(JsonNode.class);
                var task = status.path("tasks").path(0);
                if ("FAILED".equals(task.path("state").asString())) {
                    throw new IllegalStateException("connector " + cdc.connector() + " failed: " + task.path("trace").asString());
                }
                boolean active = jdbc.sql("SELECT coalesce(bool_or(active), false) FROM pg_replication_slots WHERE slot_name = ?")
                        .param(cdc.slot()).query(Boolean.class).single();
                if (active && "RUNNING".equals(task.path("state").asString()) && positionSaved()) {
                    return;
                }
                last = status.toString();
            } catch (org.springframework.web.client.HttpClientErrorException.NotFound e) {
                last = "not found yet";
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("connector " + cdc.connector() + " not streaming after " + timeout + ": " + last);
    }

    private boolean positionSaved() {
        var offsets = connect.get().uri("/connectors/{name}/offsets", cdc.connector()).retrieve().body(JsonNode.class);
        return !offsets.path("offsets").isEmpty();
    }
}
