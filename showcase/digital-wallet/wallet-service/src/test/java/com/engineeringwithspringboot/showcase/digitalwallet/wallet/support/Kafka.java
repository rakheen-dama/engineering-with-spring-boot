package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.testcontainers.kafka.KafkaContainer;

/** Compose's Kafka, which can be killed and started again: at the same address, with what it had. */
public final class Kafka implements AutoCloseable {

    private final KafkaContainer server = new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    public Kafka() {
        try (var free = new ServerSocket(0)) {
            server.setPortBindings(List.of(free.getLocalPort() + ":9092"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.start();
    }

    public String address() {
        return server.getBootstrapServers();
    }

    public void kill() {
        server.getDockerClient().killContainerCmd(server.getContainerId()).exec();
    }

    public void startAgain() {
        server.getDockerClient().startContainerCmd(server.getContainerId()).exec();
        await().atMost(Duration.ofSeconds(60)).ignoreExceptions().until(() -> {
            try (var admin = admin()) {
                return !admin.describeCluster().nodes().get().isEmpty();
            }
        });
    }

    public int partitions(String topic) throws Exception {
        try (var admin = admin()) {
            return admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions().size();
        }
    }

    public String setting(String topic, String name) throws Exception {
        var resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
        try (var admin = admin()) {
            return admin.describeConfigs(List.of(resource)).all().get().get(resource).get(name).value();
        }
    }

    private Admin admin() {
        return Admin.create(Map.of("bootstrap.servers", address(), "default.api.timeout.ms", 3_000, "request.timeout.ms", 2_000));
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

    public static String header(ConsumerRecord<String, String> message, String name) {
        var header = message.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.US_ASCII);
    }

    @Override
    public void close() {
        server.stop();
    }
}
