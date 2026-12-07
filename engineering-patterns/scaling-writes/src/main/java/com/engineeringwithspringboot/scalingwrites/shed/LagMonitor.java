package com.engineeringwithspringboot.scalingwrites.shed;

import com.engineeringwithspringboot.scalingwrites.batch.ConsumerOffsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.common.TopicPartition;
import org.springframework.stereotype.Component;

/**
 * How far behind the batch consumer is on a topic: events accepted into Kafka but not yet in
 * Postgres. Kafka knows the end of each partition; Postgres knows how far we applied
 * ({@link ConsumerOffsets}). Lag = sum of the differences.
 *
 * <p>Requests ask this on every write, so a measurement is reused for 50 ms.
 */
@Component
public class LagMonitor {

    private static final long REUSE_NANOS = 50_000_000;

    private record Sample(long lag, long takenAt) {
    }

    private final Admin admin;
    private final ConsumerOffsets offsets;
    private final Map<String, Sample> latest = new ConcurrentHashMap<>();

    public LagMonitor(Admin admin, ConsumerOffsets offsets) {
        this.admin = admin;
        this.offsets = offsets;
    }

    /** Recent lag, measured at most 50 ms ago. */
    public long lag(String topic) {
        var sample = latest.get(topic);
        if (sample != null && System.nanoTime() - sample.takenAt() < REUSE_NANOS) return sample.lag();
        synchronized (this) {   // one measurement at a time, not one per request
            sample = latest.get(topic);
            if (sample != null && System.nanoTime() - sample.takenAt() < REUSE_NANOS) return sample.lag();
            long lag = measure(topic);
            latest.put(topic, new Sample(lag, System.nanoTime()));
            return lag;
        }
    }

    /** Lag right now. Assumes the topic is never truncated, so an unconsumed partition starts at 0. */
    public long measure(String topic) {
        try {
            int partitions = admin.describeTopics(java.util.List.of(topic)).allTopicNames().get()
                    .get(topic).partitions().size();
            var request = IntStream.range(0, partitions).boxed().collect(Collectors.toMap(
                    p -> new TopicPartition(topic, p), _ -> OffsetSpec.latest()));
            var ends = admin.listOffsets(request).all().get();
            var applied = offsets.forTopic(topic);
            return ends.entrySet().stream()
                    .mapToLong(e -> Math.max(0, e.getValue().offset()
                            - applied.getOrDefault(e.getKey().partition(), 0L)))
                    .sum();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Could not read offsets for " + topic, e.getCause());
        }
    }
}
