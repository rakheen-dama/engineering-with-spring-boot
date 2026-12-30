package com.engineeringwithspringboot.showcase.uber.ride.support;

import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** Compose's Kafka with its settings, at an address that it keeps: a topic exists only once somebody declares it. */
public final class Kafka {

    private static Kafka shared;

    private final int port = Containers.freePort();
    private final GenericContainer<?> server;
    private KafkaProducer<String, String> producer;

    private Kafka() {
        server = new GenericContainer<>("apache/kafka:4.4.0").withExposedPorts(port)
                .withCreateContainerCmdModifier(Containers.limits(768, port, port))
                .withEnv(new HashMap<>(Map.ofEntries(
                        Map.entry("KAFKA_NODE_ID", "1"),
                        Map.entry("KAFKA_PROCESS_ROLES", "broker,controller"),
                        Map.entry("KAFKA_LISTENERS", "HOST://:" + port + ",CONTROLLER://:9093"),
                        Map.entry("KAFKA_ADVERTISED_LISTENERS", "HOST://127.0.0.1:" + port),
                        Map.entry("KAFKA_LISTENER_SECURITY_PROTOCOL_MAP", "HOST:PLAINTEXT,CONTROLLER:PLAINTEXT"),
                        Map.entry("KAFKA_INTER_BROKER_LISTENER_NAME", "HOST"),
                        Map.entry("KAFKA_CONTROLLER_LISTENER_NAMES", "CONTROLLER"),
                        Map.entry("KAFKA_CONTROLLER_QUORUM_VOTERS", "1@localhost:9093"),
                        Map.entry("KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR", "1"),
                        Map.entry("KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS", "0"),
                        Map.entry("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false"),
                        Map.entry("KAFKA_HEAP_OPTS", "-Xmx384m -Xms384m"))))
                .waitingFor(Wait.forLogMessage(".*Kafka Server started.*", 1)).withStartupTimeout(Duration.ofMinutes(3));
    }

    public static synchronized Kafka shared() {
        if (shared == null) {
            shared = notStarted();
            shared.start();
        }
        return shared;
    }

    /** It has its address already. */
    public static Kafka notStarted() {
        return new Kafka();
    }

    public void start() {
        server.start();
    }

    public void stop() {
        if (producer != null) {
            producer.close(Duration.ZERO);
        }
        server.stop();
    }

    /** SIGKILL. */
    public void kill() {
        Containers.kill(server);
    }

    /** At the same address, with what it had. */
    public void startAgain() {
        Containers.start(server);
        await().atMost(Duration.ofSeconds(60)).ignoreExceptions().until(() -> {
            try (var admin = admin()) {
                return !admin.describeCluster().nodes().get(5, TimeUnit.SECONDS).isEmpty();
            }
        });
    }

    /** Everything in the topic, each partition in its order. */
    public List<ConsumerRecord<String, String>> read(String topic) {
        try (var consumer = new KafkaConsumer<>(Map.<String, Object>of("bootstrap.servers", address()),
                new StringDeserializer(), new StringDeserializer())) {
            var partitions = consumer.partitionsFor(topic).stream().map(p -> new TopicPartition(topic, p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var end = consumer.endOffsets(partitions);
            var read = new ArrayList<ConsumerRecord<String, String>>();
            while (partitions.stream().anyMatch(partition -> consumer.position(partition) < end.get(partition))) {
                consumer.poll(Duration.ofMillis(200)).forEach(read::add);
            }
            return read;
        }
    }

    public List<ConsumerRecord<String, String>> read(String topic, String key) {
        return read(topic).stream().filter(message -> message.key().equals(key)).toList();
    }

    public static String header(ConsumerRecord<String, String> message, String name) {
        var header = message.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.US_ASCII);
    }

    public String address() {
        return "127.0.0.1:" + port;
    }

    public Admin admin() {
        return Admin.create(Map.of("bootstrap.servers", address()));
    }

    /** Waits until somebody has declared the topic, and until Kafka has the event. */
    public synchronized void send(String topic, String key, String value, Header... headers) {
        if (producer == null) {
            producer = new KafkaProducer<>(Map.of("bootstrap.servers", address(), "metadata.max.age.ms", "1000"),
                    new StringSerializer(), new StringSerializer());
        }
        try {
            producer.send(new ProducerRecord<>(topic, null, key, value, List.of(headers))).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Until the group has committed everything that the topic has now. */
    public void awaitApplied(String topic, String group) {
        try (var admin = admin()) {
            await("everything applied").atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(50)).ignoreExceptions()
                    .until(() -> lag(admin, topic, group) == 0);
        }
    }

    /** Deletes a topic and makes it again, as empty and with as many partitions. */
    public void remake(String topic) {
        try (var admin = admin()) {
            int partitions = admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions().size();
            admin.deleteTopics(List.of(topic)).all().get();
            await("the topic is made again").atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(20)).ignoreExceptions()
                    .until(() -> {
                        admin.createTopics(List.of(new NewTopic(topic, partitions, (short) 1))).all().get();
                        return true;
                    });
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Where the topic ends, partition by partition. */
    public Map<TopicPartition, Long> ends(String topic) {
        try (var admin = admin()) {
            var latest = new HashMap<TopicPartition, OffsetSpec>();
            admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions()
                    .forEach(p -> latest.put(new TopicPartition(topic, p.partition()), OffsetSpec.latest()));
            var ends = new HashMap<TopicPartition, Long>();
            admin.listOffsets(latest).all().get().forEach((partition, end) -> ends.put(partition, end.offset()));
            return ends;
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long lag(Admin admin, String topic, String group) throws Exception {
        Collection<TopicPartition> partitions = admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic)
                .partitions().stream().map(p -> new TopicPartition(topic, p.partition())).toList();
        var latest = new HashMap<TopicPartition, OffsetSpec>();
        partitions.forEach(p -> latest.put(p, OffsetSpec.latest()));
        var ends = admin.listOffsets(latest).all().get();
        var committed = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get();
        return partitions.stream().mapToLong(p -> {
            var at = committed.get(p);
            return ends.get(p).offset() - (at == null ? 0 : at.offset());
        }).sum();
    }
}
