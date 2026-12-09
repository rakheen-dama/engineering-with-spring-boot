package com.engineeringwithspringboot.kafka;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.RetriableException;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.serialization.StringDeserializer;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

/** Creates topics and reads back what Kafka itself reports about them: offsets and the records stored. */
public class Topics {

    /** Every application topic: three copies, and a write counts only once two of them have it (episode 4). */
    public static final short REPLICATION_FACTOR = 3;
    public static final String MIN_IN_SYNC = "2";

    private final Admin admin;
    private final String bootstrapServers;

    public Topics(Admin admin, String bootstrapServers) {
        this.admin = admin;
        this.bootstrapServers = bootstrapServers;
    }

    public Admin admin() {
        return admin;
    }

    public void create(String name, int partitions) {
        create(name, partitions, Map.of());
    }

    public void create(String name, int partitions, Map<String, String> configs) {
        var withMinIsr = new HashMap<>(configs);
        withMinIsr.putIfAbsent("min.insync.replicas", MIN_IN_SYNC);
        var topic = new NewTopic(name, partitions, REPLICATION_FACTOR).configs(withMinIsr);
        try {
            admin.createTopics(List.of(topic)).all().get();
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof TopicExistsException)) throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        awaitAllReplicasInSync(name, partitions);
    }

    /**
     * createTopics returns once the controller has recorded the topic, before every broker has taken up its
     * role. A producer that writes in that gap gets NOT_LEADER_OR_FOLLOWER (and an idempotent producer can then
     * stay stuck on OUT_OF_ORDER_SEQUENCE_NUMBER until its delivery timeout). Wait until every partition reports
     * a leader and a full ISR, and its leader answers a ListOffsets request (which only a serving leader does).
     * Until it does, ListOffsets fails with a retriable error (UNKNOWN_TOPIC_OR_PARTITION, NOT_LEADER_OR_FOLLOWER)
     * that the Admin client hands back rather than retrying, so the loop retries it.
     */
    private void awaitAllReplicasInSync(String name, int partitions) {
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        Object last = null;
        while (System.nanoTime() < deadline) {
            try {
                var description = admin.describeTopics(List.of(name)).allTopicNames().get().get(name);
                last = description;
                if (description.partitions().size() == partitions && description.partitions().stream()
                        .allMatch(p -> p.leader() != null && p.isr().size() == p.replicas().size())) {
                    var everyPartition = description.partitions().stream().collect(Collectors.toMap(
                            p -> new TopicPartition(name, p.partition()), p -> OffsetSpec.latest()));
                    admin.listOffsets(everyPartition).all().get();   // every leader serves its partition
                    return;
                }
                Thread.sleep(50);
            } catch (ExecutionException e) {
                // Not in this broker's metadata yet, or a leader not serving its partition yet: try again.
                if (!(e.getCause() instanceof RetriableException)) throw new IllegalStateException(e.getCause());
                last = e.getCause();
                sleepBriefly();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("topic " + name + " never had all replicas in sync: " + last);
    }

    private static void sleepBriefly() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** The offset the next record of each partition will get, i.e. how many records each partition holds. */
    public Map<Integer, Long> endOffsets(String topic) {
        return offsets(topic, OffsetSpec.latest());
    }

    /** The first offset still stored in each partition: above 0 once retention has deleted old segments. */
    public Map<Integer, Long> startOffsets(String topic) {
        return offsets(topic, OffsetSpec.earliest());
    }

    private Map<Integer, Long> offsets(String topic, OffsetSpec spec) {
        try {
            var partitions = admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions();
            var request = partitions.stream().collect(Collectors.toMap(
                    p -> new TopicPartition(topic, p.partition()), p -> spec));
            return admin.listOffsets(request).all().get().entrySet().stream()
                    .collect(Collectors.toMap(e -> e.getKey().partition(), e -> e.getValue().offset(), (a, b) -> a, TreeMap::new));
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Bytes the brokers hold for the topic on disk, summed over every replica (describeLogDirs). */
    public long storedBytes(String topic) {
        try {
            var brokers = admin.describeCluster().nodes().get().stream().map(n -> n.id()).toList();
            return admin.describeLogDirs(brokers).allDescriptions().get().values().stream()
                    .flatMap(dirs -> dirs.values().stream())
                    .flatMap(dir -> dir.replicaInfos().entrySet().stream())
                    .filter(e -> e.getKey().topic().equals(topic))
                    .mapToLong(e -> e.getValue().size())
                    .sum();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * Every record the topic still stores, partition by partition, in offset order, as a downstream consumer
     * sees it: {@code read_committed}, so records of aborted transactions are skipped (episode 10).
     */
    public List<ConsumerRecord<String, String>> readAll(String topic) {
        return readAll(topic, "read_committed");
    }

    /** Like {@link #readAll(String)}, with {@code read_uncommitted}: also the records of aborted transactions. */
    public List<ConsumerRecord<String, String>> readAllUncommitted(String topic) {
        return readAll(topic, "read_uncommitted");
    }

    private List<ConsumerRecord<String, String>> readAll(String topic, String isolation) {
        var ends = endOffsets(topic);
        var props = Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.ISOLATION_LEVEL_CONFIG, isolation);
        var records = new ArrayList<ConsumerRecord<String, String>>();
        try (var consumer = new KafkaConsumer<String, String>(props)) {
            var partitions = ends.keySet().stream().map(p -> new TopicPartition(topic, p)).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (partitions.stream().anyMatch(tp -> consumer.position(tp) < ends.get(tp.partition()))) {
                if (System.nanoTime() > deadline) throw new IllegalStateException("could not read " + topic + " to its end");
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
            }
        }
        records.sort(Comparator.<ConsumerRecord<String, String>>comparingInt(ConsumerRecord::partition)
                .thenComparingLong(ConsumerRecord::offset));
        return records;
    }
}
