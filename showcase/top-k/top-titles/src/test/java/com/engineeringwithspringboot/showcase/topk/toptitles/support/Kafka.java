package com.engineeringwithspringboot.showcase.topk.toptitles.support;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** Compose's Kafka with its settings, at an address that it keeps: a topic exists only once somebody declares it. */
public final class Kafka {

    /** Compose's. Not 4.3.x or 4.4.0 (PLAN.md, Decisions). */
    private static final String IMAGE = "apache/kafka:4.2.2";
    private static Kafka shared;

    private final int port = Containers.freePort();
    private final GenericContainer<?> server;
    private KafkaProducer<String, String> producer;

    private Kafka() {
        server = new GenericContainer<>(IMAGE).withExposedPorts(port)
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

    /** SIGKILL. What it has stays on its disk. */
    public void kill() {
        Containers.kill(server);
    }

    public void startAgain() {
        Containers.start(server);
    }

    public String address() {
        return "127.0.0.1:" + port;
    }

    /** As loan-counter declares it. Waits until Kafka knows it. */
    public void declare(String topic) {
        try (var admin = Admin.create(Map.of("bootstrap.servers", address()))) {
            await("the topic").atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(50)).ignoreExceptions().until(() -> {
                admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1).configs(Map.of("cleanup.policy", "compact")))).all().get();
                return true;
            });
        }
    }

    public void delete(String topic) {
        try (var admin = Admin.create(Map.of("bootstrap.servers", address()))) {
            admin.deleteTopics(List.of(topic)).all().get();
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Until Kafka has them all, in this order. */
    public synchronized void send(List<ProducerRecord<String, String>> records) {
        if (producer == null) {
            producer = new KafkaProducer<>(Map.of("bootstrap.servers", address(), "metadata.max.age.ms", "1000"),
                    new StringSerializer(), new StringSerializer());
        }
        try {
            var sent = new ArrayList<Future<?>>();
            records.forEach(record -> sent.add(producer.send(record)));
            for (var future : sent) {
                future.get();
            }
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }
}
