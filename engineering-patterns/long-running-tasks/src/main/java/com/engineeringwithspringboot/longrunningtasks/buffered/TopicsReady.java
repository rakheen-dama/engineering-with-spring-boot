package com.engineeringwithspringboot.longrunningtasks.buffered;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.RetriableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Holds the app's start until every partition it declares can be written to. (An older topic may have more; only a
 * topic just created has the gap below, and that one has exactly the declared partitions.)
 *
 * <p>Kafka reports a topic as created before its partition leaders serve it. A producer that sends
 * several batches in that gap can have the first refused (NOT_LEADER_OR_FOLLOWER) and a later one
 * accepted. The retried first batch is then out of sequence for good, and everything queued for
 * that partition waits until it expires ({@code delivery.timeout.ms}, 2 minutes).
 *
 * <p>Only a serving leader answers ListOffsets, so that is what this asks. It runs after KafkaAdmin
 * has created the topics, and before the listeners and the web server start (they have later phases).
 */
class TopicsReady implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TopicsReady.class);

    private final Supplier<Admin> kafka;
    private final Collection<NewTopic> topics;
    private final Duration atMost;
    private volatile boolean running;

    TopicsReady(Supplier<Admin> kafka, Collection<NewTopic> topics, Duration atMost) {
        this.kafka = kafka;
        this.topics = topics;
        this.atMost = atMost;
    }

    /** With Kafka down the app still starts, after the time allowed: only the strategies that use it fail. */
    @Override
    public void start() {
        if (await()) log.info("Kafka topics are ready: every declared partition has a serving leader");
        else log.warn("Kafka topics not known to be ready (waited at most {}); the first writes may be refused", atMost);
        running = true;
    }

    /** Returns false if some partition had no serving leader in the time allowed, or Kafka won't say (access denied). */
    boolean await() {
        // Made here, not as a bean: with a broker address that doesn't resolve, creating the client already throws.
        Admin admin;
        try {
            admin = kafka.get();
        } catch (KafkaException e) {
            log.warn("No Kafka client to ask whether the topics are ready", e);
            return false;
        }
        try {
            return await(admin);
        } finally {
            admin.close(Duration.ZERO);   // a plain close() would wait for a call that got no answer (up to a minute)
        }
    }

    private boolean await(Admin admin) {
        var latest = new HashMap<TopicPartition, OffsetSpec>();
        for (var topic : topics) {
            for (int p = 0; p < topic.numPartitions(); p++) latest.put(new TopicPartition(topic.name(), p), OffsetSpec.latest());
        }
        long deadline = System.nanoTime() + atMost.toNanos();
        try {
            for (long left = atMost.toNanos(); left > 0; left = deadline - System.nanoTime()) {
                try {
                    admin.listOffsets(latest).all().get(left, TimeUnit.NANOSECONDS);
                    return true;
                } catch (ExecutionException e) {
                    // "Not leader" and "unknown topic" come back to us: the Admin client doesn't retry them.
                    if (!(e.getCause() instanceof RetriableException)) {
                        log.warn("Kafka refused to say whether the topics are ready", e.getCause());
                        return false;
                    }
                    Thread.sleep(50);
                }
            }
        } catch (TimeoutException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        return false;
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return 0;
    }
}
