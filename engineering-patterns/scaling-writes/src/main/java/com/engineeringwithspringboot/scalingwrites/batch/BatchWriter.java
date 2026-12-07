package com.engineeringwithspringboot.scalingwrites.batch;

import com.engineeringwithspringboot.scalingwrites.batch.CounterDeltas.SlotKey;
import com.engineeringwithspringboot.scalingwrites.kafka.EngagementEvent;
import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch.Moment;
import com.engineeringwithspringboot.scalingwrites.support.DrainThrottle;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 4: the batch consumer behind {@code batch-log}, {@code shed} and {@code hot-split}.
 *
 * <ol>
 *   <li>Kafka hands over whatever arrived in the last 100 ms ({@code fetch.max.wait.ms}): that is
 *       the batch window.</li>
 *   <li>The batch is folded into one delta per post, and applied in ONE transaction together with
 *       the new consumer offsets.</li>
 *   <li>A batch that is delivered again (after a crash, a rebalance, a retry) finds its offsets
 *       already moved and is skipped. Nothing is lost, nothing is counted twice.</li>
 * </ol>
 *
 * Kafka-side offsets are never committed ({@code ackMode = MANUAL}, never acknowledged):
 * Postgres is the only record of how far we got, and {@link #onPartitionsAssigned} seeks there.
 */
@Component
class BatchWriter implements ConsumerSeekAware {

    /** The strategy each topic belongs to, for the crash switch. */
    private static final Map<String, String> STRATEGY = Map.of(
            Topics.BATCH_LOG, "batch-log",
            Topics.SHED, "shed",
            Topics.HOT_SPLIT, "hot-split");

    private final ConsumerOffsets offsets;
    private final CounterWriter writer;
    private final TransactionTemplate tx;
    private final CrashSwitch crashes;
    private final DrainThrottle throttle;

    BatchWriter(ConsumerOffsets offsets, CounterWriter writer, TransactionTemplate tx,
                CrashSwitch crashes, DrainThrottle throttle) {
        this.offsets = offsets;
        this.writer = writer;
        this.tx = tx;
        this.crashes = crashes;
        this.throttle = throttle;
    }

    @KafkaListener(id = "batch-writer", topics = {Topics.BATCH_LOG, Topics.SHED, Topics.HOT_SPLIT},
            batch = "true", ackMode = "MANUAL", concurrency = "4",
            properties = {"fetch.min.bytes=1048576", "fetch.max.wait.ms=100", "max.poll.records=5000"})
    void onBatch(List<ConsumerRecord<String, String>> records) {
        throttle.pace(records.size());
        var strategies = records.stream().map(r -> STRATEGY.get(r.topic())).collect(Collectors.toSet());

        tx.executeWithoutResult(_ -> {
            var next = offsets.lock(partitionsOf(records));
            var deltas = new CounterDeltas();
            for (var record : records) {
                var tp = new TopicPartition(record.topic(), record.partition());
                if (record.offset() < next.get(tp)) continue;          // applied by an earlier delivery
                add(deltas, record);
                next.put(tp, record.offset() + 1);
            }
            strategies.forEach(s -> crashes.maybeCrash(s, Moment.BEFORE_COMMIT));   // rolls back
            writer.apply(deltas);
            next.forEach(offsets::save);
        });

        strategies.forEach(s -> crashes.maybeCrash(s, Moment.AFTER_COMMIT));   // batch is redelivered
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        offsets.forgetOtherIncarnations(assignments.keySet().stream().map(TopicPartition::topic).distinct().toList());
        offsets.find(assignments.keySet()).forEach((tp, next) -> callback.seek(tp.topic(), tp.partition(), next));
    }

    /** Key {@code "42"} is post 42; key {@code "42#3"} is slot 3 of hot post 42 (episode 8). */
    private static void add(CounterDeltas deltas, ConsumerRecord<String, String> record) {
        var event = EngagementEvent.decode(record.value());
        switch (event.type()) {
            case LIKE -> {
                int hash = record.key().indexOf('#');
                int slot = hash < 0 ? SlotKey.NO_SLOT : Integer.parseInt(record.key().substring(hash + 1));
                deltas.like(event.postId(), slot, 1);
            }
            case VIEW -> deltas.view(event.postId(), 1);
        }
    }

    private static Set<TopicPartition> partitionsOf(List<ConsumerRecord<String, String>> records) {
        return records.stream()
                .map(r -> new TopicPartition(r.topic(), r.partition()))
                .collect(Collectors.toSet());
    }
}
