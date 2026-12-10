package com.engineeringwithspringboot.cdc.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.cdc.KafkaConnect;
import com.engineeringwithspringboot.cdc.Pipeline;
import com.engineeringwithspringboot.cdc.ShopConnector;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

/** Episode 3: the contract, plus what Debezium, Kafka Connect and Elasticsearch report along the way. */
class CdcIndexerTest extends IndexSyncContract {

    static final String TOPIC = ShopConnector.topic("products");

    @Autowired CdcIndexer cdc;
    @Autowired Pipeline pipeline;
    @Autowired KafkaConnect connect;
    @Autowired KafkaListenerEndpointRegistry listeners;

    @Override
    protected String strategy() {
        return "cdc";
    }

    @Test
    void elasticsearchKeepsTheRowVersionAsItsOwnVersion() {
        long dune = sync().create("Dune", new BigDecimal("9.99"));
        sync().reprice(dune, new BigDecimal("11.00"));
        sync().reprice(dune, new BigDecimal("12.00"));
        assertSearchCopyMatchesPostgres(dune);

        // version_type=external: Elasticsearch's _version is the row's version, not a count of its own writes.
        assertThat(indices.get(sync().index(), dune).orElseThrow().esVersion()).isEqualTo(3);
    }

    @Test
    void replayingTheWholeTopicChangesNothing() throws Exception {
        long dune = sync().create("Dune", new BigDecimal("9.99"));
        sync().reprice(dune, new BigDecimal("12.00"));
        long emma = sync().create("Emma", new BigDecimal("7.50"));
        sync().delete(emma);
        assertSearchCopyMatchesPostgres(dune, emma);

        // At-least-once taken to the extreme: the consumer re-reads every change ever published.
        var container = listeners.getListenerContainer(CdcIndexer.GROUP);
        container.stop();
        pipeline.rewind(CdcIndexer.GROUP, TOPIC);
        container.start();
        pipeline.awaitCaughtUp(CdcIndexer.GROUP, TOPIC);

        // Every old version was answered with 409; the copy is unchanged.
        assertSearchCopyMatchesPostgres(dune, emma);
        assertThat(indices.get(sync().index(), dune).orElseThrow().esVersion()).isEqualTo(2);
    }

    @Test
    void aPausedConnectorLosesNothingWhilePostgresKeepsTheWal() {
        long dune = sync().create("Dune", new BigDecimal("9.99"));
        assertSearchCopyMatchesPostgres(dune);

        long before;
        connect.pause(ShopConnector.NAME);
        try {   // every other test shares this connector: always resume it
            await().until(() -> "PAUSED".equals(connect.status(ShopConnector.NAME).path("tasks").path(0).path("state").asString()));
            before = pipeline.walPosition();
            sync().reprice(dune, new BigDecimal("12.00"));

            // The slot has not confirmed the change, so Postgres must keep the WAL from there on.
            assertThat(slotConfirmed()).as("slot's confirmed_flush_lsn while paused").isLessThan(before);
            assertThat(indices.get(sync().index(), dune).orElseThrow().doc().version()).as("search copy while paused").isEqualTo(1);
        } finally {
            connect.resume(ShopConnector.NAME);
        }
        assertSearchCopyMatchesPostgres(dune);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(slotConfirmed())   // and now it may recycle it
                .as("slot's confirmed_flush_lsn after resume (Connect's saved offset: %s)", connect.offsets(ShopConnector.NAME))
                .isGreaterThanOrEqualTo(before));
    }

    @Test
    void theSearchCopyCanBeRebuiltFromPostgresWhileWritesContinue() throws Exception {
        var ids = new ArrayList<Long>();
        for (int i = 0; i < 30; i++) ids.add(sync().create("Book " + i, new BigDecimal(10 + i)));
        long[] all = ids.stream().mapToLong(Long::longValue).toArray();
        assertSearchCopyMatchesPostgres(all);

        cdc.rebuild();   // empty index, then an incremental snapshot of products

        var writes = new ArrayList<Future<?>>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 10; i++) {
                long id = ids.get(i);
                writes.add(executor.submit(() -> sync().reprice(id, new BigDecimal("99.00"))));
            }
            for (int i = 25; i < 30; i++) {
                long id = ids.get(i);
                writes.add(executor.submit(() -> sync().delete(id)));
            }
        }
        for (var write : writes) write.get();   // a failed write would otherwise pass unnoticed

        assertSearchCopyMatchesPostgres(all);
    }

    private long slotConfirmed() {
        return jdbc.sql("""
                        SELECT pg_wal_lsn_diff(confirmed_flush_lsn, '0/0')::bigint
                        FROM pg_replication_slots WHERE slot_name = :slot
                        """)
                .param("slot", ShopConnector.SLOT).query(Long.class).single();
    }
}
