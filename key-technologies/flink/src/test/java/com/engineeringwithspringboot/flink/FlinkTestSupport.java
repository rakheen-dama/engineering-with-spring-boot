package com.engineeringwithspringboot.flink;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.clicks.ClickProducer;
import com.engineeringwithspringboot.flink.cluster.FlinkCluster;
import com.engineeringwithspringboot.flink.cluster.FlinkRest;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.JobContext;
import com.engineeringwithspringboot.flink.pipeline.Jobs;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.apache.flink.api.common.JobID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Shared plumbing for the contracts. Each test gets its own topic and run id. Event time is synthetic
 * (starting at {@link #T0}), so which window a click lands in never depends on the wall clock.
 */
@FlinkIntegrationTest
public abstract class FlinkTestSupport {

    /**
     * The start of event time in every test: three hours ago, on the hour, so windows line up. Recent on
     * purpose: Kafka sinks stamp records with their event time, and a timestamp older than the topic's
     * retention (7 days) lets the broker delete them (see the README).
     */
    protected static final Instant T0 = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS).minus(Duration.ofHours(3));
    /** Ticks are clicks by this pseudo-user; counts ignore keys starting with '~'. */
    protected static final String TICK = "~tick";

    @Autowired protected FlinkCluster flink;
    @Autowired protected FlinkRest rest;
    @Autowired protected ClickProducer producer;
    @Autowired protected Jobs jobs;
    @Autowired protected JdbcClient jdbc;

    protected JobContext ctx;
    protected JobID job;
    protected int partitions;
    protected long produced;

    /** A fresh topic (one partition per source subtask by default) and run id. */
    protected JobContext newRun(String strategy) {
        return newRun(strategy, 2);
    }

    protected JobContext newRun(String strategy, int partitions) {
        var id = strategy + "-" + UUID.randomUUID().toString().substring(0, 8);
        producer.createTopic(id, partitions);
        this.partitions = partitions;
        this.produced = 0;
        this.ctx = jobs.context(id, id);
        return ctx;
    }

    protected JobID start(ClickJob clickJob) {
        job = jobs.start(clickJob, ctx);
        return job;
    }

    protected static Click click(String user, Instant at) {
        return click(user, "ad-1", at);
    }

    protected static Click click(String user, String ad, Instant at) {
        return new Click(UUID.randomUUID().toString(), user, ad, at.toEpochMilli());
    }

    protected static Click click(String id, String user, String ad, Instant at) {
        return new Click(id, user, ad, at.toEpochMilli());
    }

    protected void send(List<Click> clicks) {
        acknowledged(clicks.stream().map(c -> producer.send(ctx.topic(), c)).toList());
        produced += clicks.size();
    }

    protected void send(Click... clicks) {
        send(List.of(clicks));
    }

    protected void sendTo(int partition, Click click) {
        acknowledged(List.of(producer.send(ctx.topic(), partition, click)));
        produced++;
    }

    /** Waits until Kafka acknowledged every send: a failed send must fail the test, not vanish. */
    private void acknowledged(List<java.util.concurrent.Future<org.apache.kafka.clients.producer.RecordMetadata>> sends) {
        producer.flush();
        try {
            for (var send : sends) send.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException("Kafka did not take a test record", e.getCause());
        }
    }

    /**
     * Moves event time to {@code at} on every partition. The watermark is the minimum over all
     * partitions, so one quiet partition would hold every window open (episode 4).
     */
    protected void tick(Instant at) {
        var sends = new java.util.ArrayList<java.util.concurrent.Future<org.apache.kafka.clients.producer.RecordMetadata>>();
        for (int p = 0; p < partitions; p++) {
            sends.add(producer.send(ctx.topic(), p, new Click("tick-" + UUID.randomUUID(), TICK, TICK, at.toEpochMilli())));
        }
        acknowledged(sends);
        produced += partitions;
    }

    /** Window counts this run wrote, as "user@window start" → clicks, ticks left out. */
    protected Map<String, Long> windowCounts() {
        var counts = new TreeMap<String, Long>();
        jdbc.sql("select key, window_start, clicks from window_counts where run_id = ? and key not like '~%'")
                .param(ctx.runId())
                .query((rs, n) -> counts.put(
                        rs.getString("key") + "@" + rs.getTimestamp("window_start").toInstant(), rs.getLong("clicks")))
                .list();
        return counts;
    }

    /**
     * Kills every TaskManager and waits until Flink has restarted the job from its latest checkpoint
     * and every subtask runs again.
     */
    protected void crashAndRecover() throws Exception {
        long restartsBefore = rest.restarts(job);
        flink.crashTaskManagers();
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(60))
                .until(() -> rest.restarts(job) > restartsBefore);
        flink.awaitAllTasksRunning(job);
    }

    /**
     * Waits until Flink reports that the window operator's watermark has caught up with a click at
     * {@code newest}: at least newest - 10 s - 1 ms, what a 10-second bound produces (the widest any
     * strategy here uses).
     */
    protected void awaitWatermarkAfter(Instant newest) {
        long expected = newest.minusSeconds(10).toEpochMilli() - 1;
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(30)).until(() ->
                rest.min(job, "count per user", "currentInputWatermark") >= expected);
    }

    /** Late clicks the window operator dropped (Flink metric). */
    protected long lateRecordsDropped() {
        return rest.sum(job, "count per user", "count_per_user.numLateRecordsDropped");
    }

    /** Every record value on {@code topic}, read to its end with the given isolation level. */
    protected List<byte[]> readTopic(String topic, String isolation) {
        java.util.Map<String, Object> config = java.util.Map.of(
                org.apache.kafka.clients.consumer.ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, ctx.kafkaBootstrap(),
                org.apache.kafka.clients.consumer.ConsumerConfig.ISOLATION_LEVEL_CONFIG, isolation,
                org.apache.kafka.clients.consumer.ConsumerConfig.FETCH_MAX_WAIT_MS_CONFIG, 100);
        var bytes = new org.apache.kafka.common.serialization.ByteArrayDeserializer();
        var consumer = new org.apache.kafka.clients.consumer.KafkaConsumer<>(config, bytes, bytes);
        try {
            var partitions = consumer.partitionsFor(topic).stream()
                    .map(p -> new org.apache.kafka.common.TopicPartition(topic, p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var end = consumer.endOffsets(partitions);   // read_committed: the last stable offset
            var values = new java.util.ArrayList<byte[]>();
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (partitions.stream().anyMatch(p -> consumer.position(p) < end.get(p))) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("could not read " + topic + " to " + end + " within 5 s");
                }
                for (var record : consumer.poll(Duration.ofMillis(200))) values.add(record.value());
            }
            return values;
        } finally {
            // Don't wait for in-flight fetches: the default close can block for 30 s.
            consumer.close(org.apache.kafka.clients.consumer.CloseOptions.timeout(Duration.ZERO));
        }
    }

    protected long totalCounted() {
        return windowCounts().values().stream().mapToLong(Long::longValue).sum();
    }

    protected static String at(String user, Instant windowStart) {
        return user + "@" + windowStart;
    }

    protected static Instant minutes(long m) {
        return T0.plus(Duration.ofMinutes(m));
    }

    protected static Instant seconds(long s) {
        return T0.plusSeconds(s);
    }

    @AfterEach
    void cancelJobs() {
        flink.cancelAll();
    }
}
