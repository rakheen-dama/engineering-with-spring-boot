package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import org.apache.kafka.clients.consumer.CloseOptions;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.TimeoutException;

/** The topic of the snapshots, all of it, for this instance alone: no group, no saved position. For one thread, but for {@link #wakeUp}. */
final class Topic implements AutoCloseable {

    private static final Duration ANSWERS_WITHIN = Duration.ofSeconds(5);
    private static final Duration STANDS_STILL = Duration.ofSeconds(10);
    private static final Duration A_MOMENT = Duration.ofSeconds(1);

    private final Consumer<String, String> consumer;
    private final ChangeReader reader;
    private final TopicPartition partition;

    Topic(Consumer<String, String> consumer, ChangeReader reader, String name) {
        this.consumer = consumer;
        this.reader = reader;
        this.partition = new TopicPartition(name, 0);
    }

    /** The newest change of each snapshot, from the first record to where the topic ends now. Nothing, too, if there is no topic. */
    Collection<Change> all() {
        var known = consumer.partitionsFor(partition.topic(), ANSWERS_WITHIN);
        if (known == null || known.isEmpty()) {
            return List.of();
        }
        consumer.assign(List.of(partition));
        consumer.seekToBeginning(List.of(partition));
        long end = consumer.endOffsets(List.of(partition), ANSWERS_WITHIN).get(partition);
        var newest = new Newest();
        long at = consumer.position(partition, ANSWERS_WITHIN), movedAt = System.nanoTime();
        while (at < end) {
            newest.take(A_MOMENT);
            long now = consumer.position(partition, ANSWERS_WITHIN);
            if (now > at) {
                at = now;
                movedAt = System.nanoTime();
            } else if (System.nanoTime() - movedAt > STANDS_STILL.toNanos()) {
                throw new TimeoutException("nothing came for " + STANDS_STILL.toSeconds() + " s");
            }
        }
        return newest.inOrder();
    }

    /**
     * What came since, again only the newest of each. Whoever was held up reads on to the end before anything is returned, so
     * that figures from then never reach a Redis that has nothing newer to compare them with.
     */
    Collection<Change> next(Duration atMost) {
        var newest = new Newest();
        boolean came = newest.take(atMost);
        while (came && consumer.currentLag(partition).orElse(0) > 0) {
            came = newest.take(A_MOMENT);
        }
        return newest.inOrder();
    }

    /** Throws if Kafka doesn't answer: a poll says nothing about that. */
    void askKafka() {
        consumer.endOffsets(List.of(partition), A_MOMENT);
    }

    /** What is waiting for Kafka ends. For another thread. */
    void wakeUp() {
        consumer.wakeup();
    }

    @Override
    public void close() {
        consumer.close(CloseOptions.timeout(A_MOMENT));
    }

    private final class Newest {

        private final LinkedHashMap<String, Change> changes = new LinkedHashMap<>();

        /** Whether anything came. */
        private boolean take(Duration atMost) {
            var records = consumer.poll(atMost);
            for (var record : records) {
                reader.read(record).ifPresent(change -> {
                    var held = changes.get(change.key());
                    if (held == null || held.revision() < change.revision()) {
                        changes.remove(change.key());
                        changes.put(change.key(), change);                   // at the end: sheets come before the list that names them
                    }
                });
            }
            return !records.isEmpty();
        }

        private Collection<Change> inOrder() {
            return new ArrayList<>(changes.values());
        }
    }
}
