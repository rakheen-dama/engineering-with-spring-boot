package com.engineeringwithspringboot.scalingwrites.live;

import com.engineeringwithspringboot.scalingwrites.batch.ConsumerOffsets;
import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 9, the root. One consumer, because it owns the single merged view. It folds whatever
 * arrived into one delta per comment, applies it to Postgres (offsets in the same transaction,
 * as in episode 4), and publishes one snapshot of the current totals for the broadcast nodes.
 * Snapshots are absolute totals, so publishing one twice is harmless.
 */
@Component
class RootMerger implements ConsumerSeekAware {

    private final JdbcClient jdbc;
    private final ConsumerOffsets offsets;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String, String> kafka;

    RootMerger(JdbcClient jdbc, ConsumerOffsets offsets, TransactionTemplate tx, KafkaTemplate<String, String> kafka) {
        this.jdbc = jdbc;
        this.offsets = offsets;
        this.tx = tx;
        this.kafka = kafka;
    }

    // read_committed: skip records from Kafka transactions that were aborted (episode 9b).
    // Records from producers that do not use transactions are unaffected.
    @KafkaListener(id = "live-root",
            topics = {Topics.LIVE_ROOT_FLAT, Topics.LIVE_ROOT_HIERARCHICAL, Topics.LIVE_ROOT_EXACTLY_ONCE},
            batch = "true", ackMode = "MANUAL", concurrency = "1",
            properties = {"fetch.min.bytes=1048576", "fetch.max.wait.ms=100", "max.poll.records=10000",
                    "isolation.level=read_committed"})
    void onBatch(List<ConsumerRecord<String, String>> records) {
        Map<Long, Long> totals = tx.execute(_ -> {
            var partitions = records.stream().map(r -> new TopicPartition(r.topic(), r.partition()))
                    .collect(Collectors.toSet());
            var next = offsets.lock(partitions);
            var merged = new HashMap<Long, Long>();
            for (var record : records) {
                var tp = new TopicPartition(record.topic(), record.partition());
                if (record.offset() < next.get(tp)) continue;
                Deltas.decode(record.value()).forEach((comment, n) -> merged.merge(comment, n, Long::sum));
                next.put(tp, record.offset() + 1);
            }
            merged.forEach((comment, delta) -> jdbc.sql("""
                            INSERT INTO live_comment_likes (comment_id, like_count) VALUES (?, ?)
                            ON CONFLICT (comment_id)
                            DO UPDATE SET like_count = live_comment_likes.like_count + excluded.like_count
                            """)
                    .params(comment, delta).update());
            next.forEach(offsets::save);
            // Snapshot = current totals of every comment in the batch, applied now or earlier.
            // If a publish failed after the commit, the redelivered (skipped) batch publishes again.
            return current(touched(records));
        });
        if (!totals.isEmpty()) Send.await(kafka.send(Topics.LIVE_SNAPSHOTS, Deltas.encode(totals)));
    }

    private static List<Long> touched(List<ConsumerRecord<String, String>> records) {
        return records.stream().flatMap(r -> Deltas.decode(r.value()).keySet().stream()).distinct().toList();
    }

    private Map<Long, Long> current(List<Long> comments) {
        var totals = new LinkedHashMap<Long, Long>();
        jdbc.sql("SELECT comment_id, like_count FROM live_comment_likes WHERE comment_id = ANY(?)")
                .param(comments.toArray(Long[]::new))
                .query((rs, _) -> totals.put(rs.getLong(1), rs.getLong(2))).list();
        return totals;
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        offsets.forgetOtherIncarnations(assignments.keySet().stream().map(TopicPartition::topic).distinct().toList());
        offsets.find(assignments.keySet()).forEach((tp, next) -> callback.seek(tp.topic(), tp.partition(), next));
    }
}
