package com.engineeringwithspringboot.topk.counter.consume;

import com.engineeringwithspringboot.topk.counter.CounterProperties;
import com.engineeringwithspringboot.topk.counter.Stats;
import com.engineeringwithspringboot.topk.counter.store.Counts;
import com.engineeringwithspringboot.topk.counter.window.Buckets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The views consumer: a plain {@link KafkaConsumer} on one thread, because where its position is stored is the
 * lesson (episode 5). Each poll goes to the {@link Ingest} option, which says what to write; each write is one
 * transaction on one shard. With offsets in Kafka ❌ the positions are committed to the group after the writes:
 * a crash in between replays views that are already counted. With offsets in the database, each shard stores its
 * partitions' positions in the same transaction as their counts, and the consumer starts from them.
 */
@Component
public class ViewConsumer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ViewConsumer.class);

    private final CounterProperties properties;
    private final String bootstrapServers;
    private final Ingest ingest;
    private final Timestamps timestamps;
    private final Counts counts;
    private final Stats stats;
    private final List<FlushHooks> hooks;
    private final JsonMapper json;
    private volatile boolean running;
    private volatile Thread thread;
    private volatile KafkaConsumer<String, String> consumer;
    /** Set after a failure or a loss of partitions: go back to the stored positions before polling again. */
    private boolean rewinding;

    ViewConsumer(CounterProperties properties, @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers,
                 Ingest ingest, Timestamps timestamps, Counts counts, Stats stats, ObjectProvider<FlushHooks> hooks,
                 JsonMapper json) {
        this.properties = properties;
        this.bootstrapServers = bootstrapServers;
        this.ingest = ingest;
        this.timestamps = timestamps;
        this.counts = counts;
        this.stats = stats;
        this.hooks = hooks.orderedStream().toList();
        this.json = json;
    }

    @Override
    public void start() {
        running = true;
        thread = Thread.ofPlatform().name("view-consumer").start(this::run);
    }

    @Override
    public void stop() {
        running = false;
        var c = consumer;
        if (c != null) {
            c.wakeup();
        }
        try {
            if (thread != null) {
                thread.join(Duration.ofSeconds(30));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void run() {
        try (var c = new KafkaConsumer<String, String>(config())) {
            consumer = c;
            c.subscribe(List.of(properties.topics().views()), new Positions(c));
            boolean crashed = false;
            while (running && !crashed) {
                try {
                    if (rewinding) {
                        rewind(c);               // reads the stored positions: fails too while a shard is down
                        rewinding = false;
                    }
                    var polled = poll(c);
                    if (rewinding) {
                        // Partitions were lost inside this poll (onPartitionsLost), which may still have returned
                        // records. They follow positions the rewind is about to replace: adding them would sum
                        // views that are read again from the stored positions, counting them twice. Drop them.
                        continue;
                    }
                    write(c, ingest.add(polled));
                    if (ingest.idle()) {
                        caughtUp(c);
                    }
                } catch (WakeupException e) {
                    // stop() woke the poll
                } catch (FlushHooks.Crash e) {
                    log.warn("crash: {} (nothing more is written or committed)", e.getMessage());
                    crashed = true;
                } catch (RuntimeException e) {
                    // A write, the rewind or a rebalance's position lookup failed (a shard or Redis down). Nothing
                    // is polled until the consumer is back at the last written position; it retries every second.
                    log.warn("going back to the last written position: {}", e.toString());
                    ingest.reset();
                    rewinding = true;
                    sleep();
                }
            }
            if (!crashed) {
                write(c, ingest.drain());                  // a clean stop writes what it has summed
            }
        } catch (RuntimeException e) {
            log.error("view consumer stopped", e);
        } finally {
            running = false;
        }
    }

    private List<Polled> poll(KafkaConsumer<String, String> c) {
        var records = c.poll(Duration.ofMillis(100));
        var polled = new ArrayList<Polled>(records.count());
        for (var r : records) {
            View view;
            try {
                view = json.readValue(r.value(), View.class);
            } catch (JacksonException e) {
                log.warn("skipping unreadable view at {}-{}@{}: {}", r.topic(), r.partition(), r.offset(), e.toString());
                continue;
            }
            polled.add(new Polled(r.partition(), r.offset(), copy(r),
                    new Key(view.videoId(), Buckets.minute(timestamps.of(view)))));
        }
        return polled;
    }

    /**
     * Everything polled is written, so everything before the consumer's position is: report and commit that position.
     * It can be past the last record: a transaction's commit marker, or an aborted request's records (episode 11),
     * take offsets too, and are never handed to the consumer. The commit is for lag monitoring: with offsets in the
     * database, a restart reads those instead.
     */
    private void caughtUp(KafkaConsumer<String, String> c) {
        var positions = new HashMap<TopicPartition, OffsetAndMetadata>();
        for (var partition : c.assignment()) {
            long position = c.position(partition);
            stats.reached(partition.partition(), position);
            positions.put(partition, new OffsetAndMetadata(position));
        }
        if (!positions.isEmpty()) {
            c.commitAsync(positions, null);
        }
    }

    /** The request copy a record came in (episode 11): view-ingest's record headers, when it sent any. */
    private static Copy copy(org.apache.kafka.clients.consumer.ConsumerRecord<String, String> record) {
        var key = record.headers().lastHeader("request-key");
        var copy = record.headers().lastHeader("copy");
        if (key == null || copy == null) {
            return Copy.NONE;
        }
        return new Copy(new String(key.value(), java.nio.charset.StandardCharsets.UTF_8),
                new String(copy.value(), java.nio.charset.StandardCharsets.UTF_8));
    }

    private void write(KafkaConsumer<String, String> c, List<Flush> flushes) {
        var reached = new HashMap<TopicPartition, OffsetAndMetadata>();
        for (var flush : flushes) {
            long rows = counts.write(flush);
            stats.flushed(flush.deltas().views(), rows, flush.offsets());
            hooks.forEach(h -> h.afterCommit(flush));
            flush.offsets().forEach((p, o) ->
                    reached.put(new TopicPartition(properties.topics().views(), p), new OffsetAndMetadata(o)));
        }
        if (reached.isEmpty()) {
            return;
        }
        if (properties.offsets() == CounterProperties.Offsets.KAFKA) {
            c.commitSync(reached);                         // the group's position is where a restart reads from
        } else {
            c.commitAsync(reached, null);                  // for lag monitoring only: a restart reads the database
        }
    }

    /**
     * After a failure or a loss: read again from the last position that was written. What was summed is dropped
     * here too, whatever set the rewind: it lies past those positions and is read again.
     */
    private void rewind(KafkaConsumer<String, String> c) {
        ingest.reset();
        var assigned = c.assignment();
        var stored = startPositions(c, assigned);
        for (var partition : assigned) {
            var at = stored.get(partition);
            if (at != null) {
                c.seek(partition, at);
            } else {
                c.seekToBeginning(List.of(partition));
            }
            stats.positioned(partition.partition(), at == null ? 0 : at);
        }
    }

    /** Where each partition starts: the stored position (offsets in the database) or the group's committed one. */
    private Map<TopicPartition, Long> startPositions(KafkaConsumer<String, String> c,
                                                     Collection<TopicPartition> partitions) {
        var positions = new HashMap<TopicPartition, Long>();
        if (properties.offsets() == CounterProperties.Offsets.DATABASE) {
            var stored = counts.positions(partitions.stream().map(TopicPartition::partition).toList());
            stored.forEach((p, o) -> positions.put(new TopicPartition(properties.topics().views(), p), o));
        } else {
            c.committed(new java.util.HashSet<>(partitions)).forEach((p, o) -> {
                if (o != null) {
                    positions.put(p, o.offset());
                }
            });
        }
        return positions;
    }

    private final class Positions implements ConsumerRebalanceListener {

        private final KafkaConsumer<String, String> c;

        Positions(KafkaConsumer<String, String> c) {
            this.c = c;
        }

        /** An orderly hand-over: write what was summed (and its positions) before another consumer starts. */
        @Override
        public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
            write(c, ingest.drain());
        }

        /**
         * Lost, not handed over (this consumer was thrown out of the group): another may already be counting these
         * partitions from the stored positions, so writing the pending views now would count them twice. Drop them
         * all, and read the partitions still assigned again from their stored positions. (Kafka's default here
         * calls onPartitionsRevoked, which writes.)
         */
        @Override
        public void onPartitionsLost(Collection<TopicPartition> partitions) {
            ingest.reset();
            rewinding = true;
        }

        @Override
        public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
            var positions = startPositions(c, partitions);
            for (var partition : partitions) {
                var at = positions.get(partition);
                if (at != null) {
                    c.seek(partition, at);
                }
                stats.positioned(partition.partition(), at == null ? 0 : at);
            }
        }
    }

    private Properties config() {
        var config = new Properties();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(ConsumerConfig.GROUP_ID_CONFIG, properties.group());
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 5000);
        config.put(ConsumerConfig.ALLOW_AUTO_CREATE_TOPICS_CONFIG, false);
        // Episode 11: a request sent in a transaction that aborted is never read.
        config.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        return config;
    }

    private static void sleep() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
