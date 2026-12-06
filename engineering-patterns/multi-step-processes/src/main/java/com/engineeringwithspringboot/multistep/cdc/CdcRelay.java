package com.engineeringwithspringboot.multistep.cdc;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import com.engineeringwithspringboot.multistep.choreography.OrderEvent;
import com.engineeringwithspringboot.multistep.choreography.OrderEvents;
import io.debezium.engine.ChangeEvent;
import io.debezium.engine.DebeziumEngine;
import io.debezium.engine.format.Json;
import io.debezium.engine.format.KeyValueHeaderChangeEventFormat;
import io.debezium.engine.format.SimpleString;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Episode 11: Debezium, embedded in the app, reading {@code cdc_outbox} inserts from the
 * write-ahead log through a logical replication slot. Its outbox event router turns each
 * insert into a message on {@code order-events}: key = order id, value = the payload.
 * We publish each one, wait for Kafka's acknowledgement, and only then tell Debezium the
 * record is done. Its position (an LSN) is saved in Postgres, so after a restart it carries
 * on from there. That is at-least-once: after a crash, a few events may be published again,
 * and the workers' inbox absorbs them.
 *
 * <p>The replication slot belongs to one reader, so exactly one instance runs this
 * ({@code multistep.cdc.enabled}). While nobody reads the slot, Postgres keeps the WAL it
 * hasn't confirmed. compose.yaml caps that with {@code max_slot_wal_keep_size}.
 */
@Component
public class CdcRelay implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(CdcRelay.class);

    private final JdbcConnectionDetails database;
    private final OrderEvents events;
    private final boolean enabled;
    private final Duration heartbeat;
    private final String name;                 // connector name, topic prefix and slot name
    private volatile DebeziumEngine<ChangeEvent<String, String>> engine;
    private volatile ExecutorService thread;
    private volatile boolean failed;

    @Autowired
    public CdcRelay(JdbcConnectionDetails database, OrderEvents events, MultiStepProperties properties) {
        this(database, events, properties.cdc().enabled(), properties.cdc().heartbeat(), "multistep");
    }

    /** Tests use another name, so a second relay gets its own slot and doesn't clash with the app's. */
    CdcRelay(JdbcConnectionDetails database, OrderEvents events, boolean enabled, Duration heartbeat, String name) {
        this.database = database;
        this.events = events;
        this.enabled = enabled;
        this.heartbeat = heartbeat;
        this.name = name;
    }

    @Override
    public synchronized void start() {
        if (!enabled || isRunning()) {
            return;
        }
        if (engine != null) {
            shutDown(engine, thread);                     // the previous one died: clear it away first
        }
        var streaming = new CompletableFuture<Void>();
        var newEngine = DebeziumEngine.create(KeyValueHeaderChangeEventFormat.of(SimpleString.class, Json.class, SimpleString.class))
                .using(debeziumProperties())
                .using(new DebeziumEngine.ConnectorCallback() {
                    @Override
                    public void pollingStarted() {
                        streaming.complete(null);         // the slot exists and changes are flowing
                    }
                })
                .using((success, message, error) -> {
                    if (!streaming.isDone()) {
                        // Failed before streaming (bad credentials, wal_level not logical, slot in use...).
                        streaming.completeExceptionally(new IllegalStateException("CDC relay could not start: " + message, error));
                    } else if (!success) {
                        // Died after starting. Say so loudly: a silent relay means stalled orders and a growing WAL.
                        failed = true;
                        log.error("CDC relay stopped; events from cdc_outbox are no longer published: {}", message, error);
                    }
                })
                .notifying(this::publish)
                .build();
        var newThread = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("cdc-relay-" + name).factory());
        newThread.execute(newEngine);
        try {
            streaming.get(60, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            shutDown(newEngine, newThread);
            throw (IllegalStateException) e.getCause();
        } catch (TimeoutException e) {
            shutDown(newEngine, newThread);
            throw new IllegalStateException("CDC relay did not start streaming within 60 s (slot " + name + "_outbox)");
        } catch (InterruptedException e) {
            shutDown(newEngine, newThread);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while starting the CDC relay", e);
        }
        engine = newEngine;
        thread = newThread;
        failed = false;
    }

    /** Called by Debezium with a batch of outbox inserts, in commit order. */
    private void publish(List<ChangeEvent<String, String>> records,
                         DebeziumEngine.RecordCommitter<ChangeEvent<String, String>> committer) throws InterruptedException {
        for (var record : records) {
            if (OrderEvents.TOPIC.equals(record.destination()) && record.value() != null) {
                // Parsed once, outside the retry loop: a payload we can't read stops the relay
                // (loudly) instead of being retried forever.
                publishUntilAcknowledged(events.parse(record.value()));
            }
            committer.markProcessed(record);        // heartbeats included: they move the slot forward
        }
        committer.markBatchFinished();
    }

    private void publishUntilAcknowledged(OrderEvent event) throws InterruptedException {
        while (true) {
            try {
                events.send(event);
                return;
            } catch (RuntimeException kafkaUnavailable) {
                log.warn("CDC relay could not publish, retrying: {}", kafkaUnavailable.toString());
                TimeUnit.SECONDS.sleep(1);          // back off; nothing is marked processed until it's sent
            }
        }
    }

    @Override
    public synchronized void stop() {
        if (engine != null) {
            shutDown(engine, thread);
            engine = null;
            thread = null;
        }
    }

    /** Running means streaming: false after a failure, so it shows up wherever lifecycle state is checked. */
    @Override
    public boolean isRunning() {
        return engine != null && !failed;
    }

    private static void shutDown(DebeziumEngine<?> engine, ExecutorService thread) {
        try {
            engine.close();
        } catch (IOException e) {
            log.warn("Closing the CDC relay failed", e);
        } catch (IllegalStateException alreadyShutDown) {
            // The engine stops itself when it fails; nothing left to close.
        }
        thread.shutdown();
        try {
            if (!thread.awaitTermination(10, TimeUnit.SECONDS)) {
                thread.shutdownNow();
                if (!thread.awaitTermination(5, TimeUnit.SECONDS)) {
                    // Don't let a second engine open the same slot while this one may still hold it.
                    throw new IllegalStateException("CDC relay thread did not stop");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Start before the web server and the scheduled jobs, so no outbox insert happens before the slot exists. */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE - 4096;
    }

    private Properties debeziumProperties() {
        var url = URI.create(database.getJdbcUrl().substring("jdbc:".length()));   // postgresql://host:port/db?...
        var p = new Properties();
        p.setProperty("name", name + "-outbox");
        p.setProperty("connector.class", "io.debezium.connector.postgresql.PostgresConnector");
        p.setProperty("database.hostname", url.getHost());
        p.setProperty("database.port", Integer.toString(url.getPort() == -1 ? 5432 : url.getPort()));
        p.setProperty("database.dbname", url.getPath().substring(1));
        p.setProperty("database.user", database.getUsername());
        p.setProperty("database.password", database.getPassword());
        p.setProperty("topic.prefix", name);

        // Read the WAL with Postgres's built-in decoder; watch only the outbox table.
        p.setProperty("plugin.name", "pgoutput");
        p.setProperty("slot.name", name + "_outbox");
        p.setProperty("publication.name", name + "_outbox_pub");
        p.setProperty("publication.autocreate.mode", "filtered");
        p.setProperty("table.include.list", "public.cdc_outbox");
        p.setProperty("snapshot.mode", "no_data");                  // the table is always empty anyway
        p.setProperty("tombstones.on.delete", "false");
        p.setProperty("heartbeat.interval.ms", Long.toString(heartbeat.toMillis()));
        // How long the connector waits for more changes before handing over a batch. The
        // default, 500 ms, is paid on every hop of a choreography: k6 measured 2.6 s per
        // one-at-a-time order with it, against 1.1 s for the 100 ms polling relay.
        p.setProperty("poll.interval.ms", "50");

        // Outbox event router: insert row -> message on order-events, key = aggregateid, value = payload.
        p.setProperty("transforms", "outbox");
        p.setProperty("transforms.outbox.type", "io.debezium.transforms.outbox.EventRouter");
        p.setProperty("transforms.outbox.route.topic.replacement", OrderEvents.TOPIC);
        p.setProperty("transforms.outbox.table.fields.additional.placement", "type:header:eventType");
        p.setProperty("transforms.outbox.table.expand.json.payload", "true");
        p.setProperty("converter.schemas.enable", "false");

        // Where it has got to, kept in our Postgres (table created on first start).
        p.setProperty("offset.storage", "io.debezium.storage.jdbc.offset.JdbcOffsetBackingStore");
        p.setProperty("offset.storage.jdbc.connection.url", database.getJdbcUrl());
        p.setProperty("offset.storage.jdbc.connection.user", database.getUsername());
        p.setProperty("offset.storage.jdbc.connection.password", database.getPassword());
        p.setProperty("offset.storage.jdbc.table.name", "debezium_offsets");
        p.setProperty("offset.flush.interval.ms", "1000");
        return p;
    }
}
