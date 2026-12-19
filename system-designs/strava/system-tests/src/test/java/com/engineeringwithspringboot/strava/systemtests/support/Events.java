package com.engineeringwithspringboot.strava.systemtests.support;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

/** The activities topic, as Kafka has it: to wait for leaderboard-service, and to deliver events twice. */
public final class Events {

    private final SystemUnderTest system;

    public Events(SystemUnderTest system) {
        this.system = system;
    }

    /** Waits until activity-service has sent everything and leaderboard-service has applied it. */
    public void awaitApplied() {
        try (var consumer = consumer()) {
            var partitions = partitions(consumer);
            await().alias("leaderboard-service applied every event").atMost(Duration.ofSeconds(30))
                    .pollInterval(Duration.ofMillis(100)).until(() -> {
                        if (outbox() > 0) {
                            return false;
                        }
                        var committed = consumer.committed(new java.util.HashSet<>(partitions));
                        return consumer.endOffsets(partitions).entrySet().stream().allMatch(end -> end.getValue() == 0
                                || committed.get(end.getKey()) != null
                                && committed.get(end.getKey()).offset() >= end.getValue());
                    });
        }
    }

    /** Puts every event on the topic a second time, as a relay does that died before it noted what it had sent. */
    public int deliverAllAgain() {
        var records = new ArrayList<ProducerRecord<String, String>>();
        try (var consumer = consumer()) {
            var partitions = partitions(consumer);
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            long expected = consumer.endOffsets(partitions).values().stream().mapToLong(Long::longValue).sum();
            while (records.size() < expected) {
                consumer.poll(Duration.ofMillis(200))
                        .forEach(r -> records.add(new ProducerRecord<>(r.topic(), r.partition(), r.key(), r.value())));
            }
        }
        try (var producer = new KafkaProducer<>(Map.<String, Object>of("bootstrap.servers", Infra.kafka()),
                new StringSerializer(), new StringSerializer())) {
            records.forEach(producer::send);
        }
        return records.size();
    }

    private KafkaConsumer<String, String> consumer() {
        return new KafkaConsumer<>(Map.<String, Object>of("bootstrap.servers", Infra.kafka(), "group.id",
                system.leaderboardGroup(), "enable.auto.commit", "false"), new StringDeserializer(),
                new StringDeserializer());
    }

    private List<TopicPartition> partitions(KafkaConsumer<String, String> consumer) {
        return consumer.partitionsFor(system.topic("activities")).stream()
                .map(p -> new TopicPartition(p.topic(), p.partition())).toList();
    }

    private long outbox() throws java.sql.SQLException {
        long waiting = 0;
        for (int i = 0; i < system.shards(); i++) {
            try (var connection = system.shard(i); var statement = connection.createStatement();
                 var rs = statement.executeQuery("SELECT count(*) FROM outbox")) {
                rs.next();
                waiting += rs.getLong(1);
            }
        }
        return waiting;
    }
}
