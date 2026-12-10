package com.engineeringwithspringboot.cdc.migration;

import com.engineeringwithspringboot.cdc.CdcProperties;
import com.engineeringwithspringboot.cdc.KafkaConnect;
import com.engineeringwithspringboot.cdc.Target;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The migration is two connectors and no application code: a Debezium source reading the shop database's WAL
 * into a topic, and Debezium's JDBC sink upserting that topic into shop_v2 (and deleting on tombstones).
 */
@Component
class MigrationConnectors {

    /**
     * One run's names: connectors, slot, publication and topic prefix. Unique per run, also across restarts:
     * Kafka Connect keeps a deleted connector's offsets, and a source that finds offsets skips its snapshot.
     */
    record Run(String name) {
        static Run next(String strategy) {
            return new Run(strategy + "-" + Long.toString(System.currentTimeMillis(), 36));
        }

        String source() { return name + "-source"; }
        String sink() { return name + "-sink"; }
        String slot() { return name.replace('-', '_'); }
        String topic() { return slot() + ".public.products"; }
    }

    private final KafkaConnect connect;
    private final CdcProperties properties;
    private final JdbcClient source;
    private final Target target;

    MigrationConnectors(KafkaConnect connect, CdcProperties properties, JdbcClient source, Target target) {
        this.connect = connect;
        this.properties = properties;
        this.source = source;
        this.target = target;
    }

    /**
     * {@code snapshotMode} is the whole lesson: {@code initial} creates the slot, then reads the table as of the
     * slot's starting point, then streams from that point, so the two meet exactly. {@code no_data} only streams.
     */
    void startSource(Run run, String snapshotMode) {
        var c = new LinkedHashMap<String, String>();
        c.put("connector.class", "io.debezium.connector.postgresql.PostgresConnector");
        c.put("plugin.name", "pgoutput");
        c.put("database.hostname", properties.connect().sourceHost());
        c.put("database.port", "5432");
        c.put("database.dbname", properties.source().database());
        c.put("database.user", properties.source().username());
        c.put("database.password", properties.source().password());
        c.put("topic.prefix", run.slot());
        c.put("slot.name", run.slot());
        c.put("publication.name", run.slot());
        c.put("publication.autocreate.mode", "filtered");
        c.put("table.include.list", "public.products");
        c.put("snapshot.mode", snapshotMode);
        c.putAll(jsonWithSchemas());   // the JDBC sink needs each event's schema to write typed columns
        connect.put(run.source(), c);
    }

    void startSink(Run run) {
        var c = new LinkedHashMap<String, String>();
        c.put("connector.class", "io.debezium.connector.jdbc.JdbcSinkConnector");
        c.put("topics", run.topic());
        c.put("connection.url", "jdbc:postgresql://%s:5432/shop_v2".formatted(properties.connect().targetHost()));
        c.put("connection.username", properties.target().username());
        c.put("connection.password", properties.target().password());
        c.put("insert.mode", "upsert");                     // INSERT ... ON CONFLICT (id) DO UPDATE
        c.put("delete.enabled", "true");                    // a tombstone deletes the row
        c.put("primary.key.mode", "record_key");
        c.put("schema.evolution", "none");                  // shop_v2's schema comes from our own migration
        c.put("collection.name.format", "${source.table}"); // shop.public.products -> table products
        c.put("use.time.zone", "UTC");
        c.putAll(jsonWithSchemas());
        connect.put(run.sink(), c);
    }

    private static Map<String, String> jsonWithSchemas() {
        return Map.of(
                "key.converter", "org.apache.kafka.connect.json.JsonConverter",
                "key.converter.schemas.enable", "true",
                "value.converter", "org.apache.kafka.connect.json.JsonConverter",
                "value.converter.schemas.enable", "true");
    }

    void awaitRunning(Run run) {
        connect.awaitRunning(run.source(), Duration.ofMinutes(1));
        connect.awaitRunning(run.sink(), Duration.ofMinutes(1));
    }

    /** True once the run's replication slot exists (it may not be streaming yet). */
    boolean slotExists(Run run) {
        return source.sql("SELECT EXISTS (SELECT 1 FROM pg_replication_slots WHERE slot_name = :slot)")
                .param("slot", run.slot()).query(Boolean.class).single();
    }

    boolean streaming(Run run) {
        return source.sql("SELECT coalesce(bool_or(active), false) FROM pg_replication_slots WHERE slot_name = :slot")
                .param("slot", run.slot()).query(Boolean.class).single();
    }

    void await(java.util.function.BooleanSupplier condition, String what) {
        var deadline = Instant.now().plus(Duration.ofMinutes(1));
        while (!condition.getAsBoolean()) {
            if (Instant.now().isAfter(deadline)) throw new IllegalStateException("timed out waiting for " + what);
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    private Run owner;   // shop_v2 is one target: one migration run at a time, whichever strategy

    /** Starts a run that owns shop_v2, or refuses if another run (of either strategy) still owns it. */
    synchronized Run claim(String strategy) {
        if (owner != null) throw new IllegalStateException(owner.name() + " owns shop_v2; reset it first");
        owner = Run.next(strategy);
        return owner;
    }

    /**
     * Removes the connectors, then the slot (once nothing holds it) and the publication; empties shop_v2.
     * Ownership is released only once all of that has succeeded, so a failed teardown can be retried.
     */
    synchronized void tearDown(Run run) {
        if (run != owner) throw new IllegalStateException(run.name() + " does not own shop_v2");
        connect.delete(run.sink());
        connect.delete(run.source());
        await(() -> !streaming(run), "slot " + run.slot() + " to be released");
        source.sql("SELECT pg_drop_replication_slot(slot_name) FROM pg_replication_slots WHERE slot_name = :slot")
                .param("slot", run.slot()).query(Object.class).list();
        source.sql("DROP PUBLICATION IF EXISTS " + run.slot()).update();
        target.shopV2().sql("TRUNCATE products").update();
        owner = null;
    }
}
