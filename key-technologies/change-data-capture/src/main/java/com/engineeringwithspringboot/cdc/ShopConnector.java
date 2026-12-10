package com.engineeringwithspringboot.cdc;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Registers the {@code shop} Debezium connector with Kafka Connect at startup. It reads the shop database's
 * write-ahead log through replication slot {@code shop} and publishes one topic per table:
 * {@code shop.public.products}, {@code shop.public.orders}, ... The app never writes to Kafka itself.
 */
@Component
public class ShopConnector implements ApplicationRunner {

    public static final String NAME = "shop";
    public static final String SLOT = "shop";

    private static final Logger log = LoggerFactory.getLogger(ShopConnector.class);

    private final KafkaConnect connect;
    private final CdcProperties properties;
    private final JdbcClient jdbc;

    ShopConnector(KafkaConnect connect, CdcProperties properties, JdbcClient jdbc) {
        this.connect = connect;
        this.properties = properties;
        this.jdbc = jdbc;
    }

    public static String topic(String table) {
        return NAME + ".public." + table;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.connect().register()) return;
        var started = Instant.now();
        connect.put(NAME, config());
        connect.awaitRunning(NAME, Duration.ofMinutes(1));
        awaitStreaming();
        log.info("Debezium connector '{}' is streaming from slot '{}' ({} ms)", NAME, SLOT,
                Duration.between(started, Instant.now()).toMillis());
    }

    Map<String, String> config() {
        var c = new LinkedHashMap<String, String>();
        c.put("connector.class", "io.debezium.connector.postgresql.PostgresConnector");
        c.put("plugin.name", "pgoutput");                 // Postgres's built-in logical decoding output plugin
        c.put("database.hostname", properties.connect().sourceHost());
        c.put("database.port", "5432");
        c.put("database.dbname", properties.source().database());
        c.put("database.user", properties.source().username());
        c.put("database.password", properties.source().password());
        c.put("topic.prefix", NAME);
        c.put("slot.name", SLOT);                         // Postgres keeps WAL until this slot confirms it
        c.put("publication.name", NAME);
        c.put("publication.autocreate.mode", "filtered"); // publish only the tables below
        c.put("table.include.list", String.join(",", "public.products", "public.orders", "public.outbox_events",
                "public.profiles", "public.reservations", "public.debezium_signal", "public.cdc_markers"));
        c.put("signal.data.collection", "public.debezium_signal");   // episode 3: ask for a re-snapshot with a row
        // How long the task waits for new WAL changes before handing a batch to Connect. The default, 500 ms, was
        // most of the measured sync lag (p50 547 ms); 50 ms brought it to p50 86 ms (README, Results).
        c.put("poll.interval.ms", "50");
        c.put("decimal.handling.mode", "string");         // "9.99", not base64-encoded bytes
        c.put("key.converter", "org.apache.kafka.connect.json.JsonConverter");
        c.put("key.converter.schemas.enable", "false");
        c.put("value.converter", "org.apache.kafka.connect.json.JsonConverter");
        c.put("value.converter.schemas.enable", "false");
        return c;
    }

    /** The slot is active once Debezium has finished its initial snapshot and started reading the WAL. */
    private void awaitStreaming() {
        var deadline = Instant.now().plus(Duration.ofMinutes(1));
        while (Instant.now().isBefore(deadline)) {
            boolean active = jdbc.sql("SELECT coalesce(bool_or(active), false) FROM pg_replication_slots WHERE slot_name = :slot")
                    .param("slot", SLOT).query(Boolean.class).single();
            if (active) return;
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted waiting for slot " + SLOT, e);
            }
        }
        throw new IllegalStateException("replication slot " + SLOT + " never became active");
    }
}
