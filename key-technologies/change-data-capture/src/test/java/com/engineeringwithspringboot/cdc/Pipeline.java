package com.engineeringwithspringboot.cdc;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * Barriers built from what the pipeline itself reports, so tests wait for "everything has been applied"
 * instead of sleeping. {@link #awaitApplied}, called after the test's writes have committed:
 * <ol>
 *   <li>Postgres: note the WAL position, then commit a row to {@code cdc_markers} (a captured table).</li>
 *   <li>Kafka Connect: Debezium's saved source offset reaches that position. Debezium publishes in commit order,
 *       so every change that committed before the marker is now in Kafka.</li>
 *   <li>Kafka: the consumer group's committed offset has reached the topic's end offset.</li>
 * </ol>
 * (A WAL position taken <em>before</em> the writes is not enough: a transaction's first change can be published,
 * and its offset saved, before its last one.)
 */
@TestComponent
public class Pipeline implements DisposableBean {

    private final JdbcClient jdbc;
    private final KafkaConnect connect;
    private final Admin admin;

    Pipeline(JdbcClient jdbc, KafkaConnect connect, KafkaAdmin kafkaAdmin) {
        this.jdbc = jdbc;
        this.connect = connect;
        this.admin = Admin.create(kafkaAdmin.getConfigurationProperties());
    }

    /**
     * The shop database's current WAL insert position, as a number comparable to Debezium's {@code lsn}.
     * Every change written from now on starts at this position or later.
     */
    public long walPosition() {
        return jdbc.sql("SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), '0/0')::bigint").query(Long.class).single();
    }

    /** Waits until Debezium has published (and Connect saved) a change written at or after {@code walPosition}. */
    public void awaitPublishedAfter(long walPosition) {
        await("Debezium's offset passes WAL position " + walPosition).atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(100))
                .until(() -> connect.sourceLsn(ShopConnector.NAME) >= walPosition);
    }

    /** Waits until the group has consumed everything on the topic. */
    public void awaitCaughtUp(String group, String topic) {
        await(group + " catches up on " + topic).atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100))
                .until(() -> lag(group, topic) == 0);
    }

    /** Waits until everything committed so far is in Kafka (see the class comment). */
    public void fence() {
        long position = walPosition();
        jdbc.sql("INSERT INTO cdc_markers DEFAULT VALUES").update();
        awaitPublishedAfter(position);
    }

    /** Everything committed so far has been consumed by {@code group}. Call it after the writes. */
    public void awaitApplied(String group, String topic) {
        fence();
        awaitCaughtUp(group, topic);
    }

    public long lag(String group, String topic) throws ExecutionException, InterruptedException {
        var partition = new TopicPartition(topic, 0);
        long end = admin.listOffsets(Map.of(partition, OffsetSpec.latest())).partitionResult(partition).get().offset();
        var committed = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get().get(partition);
        return end - (committed == null ? 0 : committed.offset());
    }

    /** Moves the group back to the start of the topic: the next poll re-reads every change. Stop its listener first. */
    public void rewind(String group, String topic) throws ExecutionException, InterruptedException {
        admin.alterConsumerGroupOffsets(group, Map.of(new TopicPartition(topic, 0), new OffsetAndMetadata(0))).all().get();
    }

    @Override
    public void destroy() {
        admin.close();
    }
}
