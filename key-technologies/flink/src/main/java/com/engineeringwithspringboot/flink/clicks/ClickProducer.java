package com.engineeringwithspringboot.flink.clicks;

import com.engineeringwithspringboot.flink.cluster.FlinkProperties;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/** The app side: puts clicks on a Kafka topic, keyed by user. Flink reads them from there. */
@Component
public class ClickProducer implements DisposableBean {

    private static final ClickSchema SCHEMA = new ClickSchema();

    private final KafkaProducer<String, byte[]> producer;
    private final Admin admin;

    public ClickProducer(FlinkProperties properties) {
        Map<String, Object> config = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.kafkaBootstrap(),
                ProducerConfig.ACKS_CONFIG, "all");
        this.producer = new KafkaProducer<>(config, new StringSerializer(), new ByteArraySerializer());
        this.admin = Admin.create(Map.of("bootstrap.servers", properties.kafkaBootstrap()));
    }

    public void createTopic(String topic, int partitions) {
        try {
            admin.createTopics(List.of(new NewTopic(topic, partitions, (short) 1))).all().get();
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof TopicExistsException)) throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        awaitLeaders(topic);
    }

    /**
     * createTopics returns once the controller has recorded the topic, before the broker serves it. A producer that
     * writes in that gap gets NOT_LEADER_OR_FOLLOWER, and the idempotent producer (on by default with acks=all) can then
     * stay stuck until its delivery timeout: CI, 2026-12-14, "Expiring 16 record(s) ... 120000 ms" on a busy runner.
     * Wait until every partition names a leader and that leader answers ListOffsets, which only a serving leader does
     * (the same wait as the kafka module's Topics.create).
     */
    private void awaitLeaders(String topic) {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(30).toNanos();
        Object last = null;
        while (true) {
            try {
                var partitions = admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions();
                last = partitions;
                if (partitions.stream().allMatch(p -> p.leader() != null && !p.leader().isEmpty())) {
                    admin.listOffsets(partitions.stream().collect(java.util.stream.Collectors.toMap(
                            p -> new org.apache.kafka.common.TopicPartition(topic, p.partition()),
                            p -> org.apache.kafka.clients.admin.OffsetSpec.latest()))).all().get();
                    return;   // every leader serves its partition
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } catch (ExecutionException e) {
                // Not in this broker's metadata yet, or a leader not serving its partition yet: try again.
                if (!(e.getCause() instanceof org.apache.kafka.common.errors.RetriableException)) {
                    throw new IllegalStateException(e.getCause());
                }
                last = e.getCause();
            }
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("no serving leader for every partition of " + topic + ": " + last);
            }
            try {
                Thread.sleep(50);   // polling the broker
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    public int partitions(String topic) {
        try {
            return admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions().size();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    /**
     * Messages of {@code topic} the consumer group has not committed yet, as Kafka reports it. Flink
     * commits its offsets when a checkpoint completes; a job started without state resumes from them.
     */
    public long lag(String group, String topic) {
        try {
            var committed = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get();
            var partitions = admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions().stream()
                    .map(p -> new org.apache.kafka.common.TopicPartition(topic, p.partition())).toList();
            var latest = admin.listOffsets(partitions.stream().collect(java.util.stream.Collectors.toMap(
                    p -> p, p -> org.apache.kafka.clients.admin.OffsetSpec.latest()))).all().get();
            long lag = 0;
            for (var partition : partitions) {
                var offset = committed.get(partition);
                lag += latest.get(partition).offset() - (offset == null ? 0 : offset.offset());
            }
            return lag;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    /** Kafka picks the partition from the key (the user), so one user's clicks stay in order. */
    public Future<RecordMetadata> send(String topic, Click click) {
        return producer.send(new ProducerRecord<>(topic, click.userId(), SCHEMA.serialize(click)));
    }

    public Future<RecordMetadata> send(String topic, int partition, Click click) {
        return producer.send(new ProducerRecord<>(topic, partition, click.userId(), SCHEMA.serialize(click)));
    }

    /** Any other event (episode 9's transactions and accounts), already serialized. */
    public Future<RecordMetadata> send(String topic, String key, byte[] value) {
        return producer.send(new ProducerRecord<>(topic, key, value));
    }

    public Future<RecordMetadata> send(String topic, int partition, String key, byte[] value) {
        return producer.send(new ProducerRecord<>(topic, partition, key, value));
    }

    /** Flushes, then fails if Kafka did not take one of {@code sends}: callers must not report a lost record as sent. */
    public void awaitAcknowledged(List<Future<RecordMetadata>> sends) {
        producer.flush();
        for (var send : sends) {
            try {
                send.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } catch (ExecutionException e) {
                throw new IllegalStateException("Kafka did not take a record", e.getCause());
            }
        }
    }

    public void flush() {
        producer.flush();
    }

    @Override
    public void destroy() {
        producer.close();
        admin.close();
    }
}
