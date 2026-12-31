package com.engineeringwithspringboot.showcase.topk.loaningest.support;

import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.yaml.snakeyaml.Yaml;

/** Compose's Kafka: its image, settings and limits, at an address that it keeps when it is killed and started again. */
public final class Kafka {

    private static final String COMPOSES_PORT = "31122";
    private static Kafka shared;

    private final int port = Containers.freePort();
    private final GenericContainer<?> server;

    private Kafka() {
        var kafka = compose();
        var environment = new HashMap<String, String>();
        ((Map<?, ?>) kafka.get("environment")).forEach((name, value) ->
                environment.put(name.toString(), value.toString().replace(COMPOSES_PORT, Integer.toString(port))));
        server = new GenericContainer<>(kafka.get("image").toString()).withExposedPorts(port)
                .withCreateContainerCmdModifier(Containers.limits(768, port, port).andThen(cmd -> cmd.withHostName("kafka")))
                .withEnv(environment)
                .waitingFor(Wait.forLogMessage(".*Kafka Server started.*", 1)).withStartupTimeout(Duration.ofMinutes(3));
    }

    /** One for the whole test run. Nobody breaks it. */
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
        server.stop();
    }

    /** SIGKILL. */
    public void kill() {
        Containers.kill(server);
    }

    /** At the same address, with what it had. */
    public void startAgain() {
        Containers.start(server);
    }

    /** It stands still: connections stay open, and nobody answers. */
    public void freeze() {
        Containers.pause(server);
    }

    public void goOn() {
        Containers.goOn(server);
    }

    public String address() {
        return "127.0.0.1:" + port;
    }

    public Admin admin() {
        return Admin.create(Map.of("bootstrap.servers", address()));
    }

    /**
     * What a reader of committed records gets from the topic, each partition in its order. It waits until it could read all that is
     * there now: no transaction in front of it is open any more.
     */
    public List<ConsumerRecord<String, String>> committed(String topic) {
        try (var consumer = new KafkaConsumer<>(Map.<String, Object>of("bootstrap.servers", address(), "isolation.level", "read_committed"),
                new StringDeserializer(), new StringDeserializer())) {
            var partitions = consumer.partitionsFor(topic).stream().map(p -> new TopicPartition(topic, p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var ends = ends(topic);
            var read = new ArrayList<ConsumerRecord<String, String>>();
            await("everything before now is committed or taken back").atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(1))
                    .pollInSameThread().until(() -> {
                        consumer.poll(Duration.ofMillis(100)).forEach(read::add);
                        return partitions.stream().allMatch(partition -> consumer.position(partition) >= ends.get(partition));
                    });
            return read;
        }
    }

    /** Where the topic ends, records of open transactions included. */
    public Map<TopicPartition, Long> ends(String topic) {
        try (var consumer = new KafkaConsumer<>(Map.<String, Object>of("bootstrap.servers", address()),
                new StringDeserializer(), new StringDeserializer())) {
            return consumer.endOffsets(consumer.partitionsFor(topic).stream().map(p -> new TopicPartition(topic, p.partition())).toList());
        }
    }

    /** The names of transactional producers that Kafka knows and that begin so. */
    public List<String> names(String prefix) {
        try (var admin = admin()) {
            return admin.listTransactions().all().get(20, TimeUnit.SECONDS).stream().map(t -> t.transactionalId())
                    .filter(name -> name.startsWith(prefix)).toList();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String header(ConsumerRecord<String, String> message, String name) {
        var header = message.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static Map<String, Object> compose() {
        try {
            Map<String, Map<String, Map<String, Object>>> compose = new Yaml().load(Files.readString(Path.of("../compose.yaml")));
            return compose.get("services").get("kafka");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
