package com.engineeringwithspringboot.kafka;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Network;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * A real multi-node KRaft cluster in Testcontainers: every node is broker and controller, as in compose.yaml.
 * Testcontainers' {@link KafkaContainer} is a single node; this wires several of them into one quorum.
 */
public final class KafkaCluster implements AutoCloseable {

    public static final DockerImageName IMAGE = DockerImageName.parse("apache/kafka:4.4.0");

    private final Network network;
    private final List<KafkaContainer> nodes;
    private final java.util.Set<Integer> paused = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private KafkaCluster(Network network, List<KafkaContainer> nodes) {
        this.network = network;
        this.nodes = nodes;
    }

    public static KafkaCluster start(int size) {
        return start(size, Map.of());
    }

    /** {@code extraEnv} adds or overrides broker settings, e.g. {@code KAFKA_REPLICA_LAG_TIME_MAX_MS}. */
    public static KafkaCluster start(int size, Map<String, String> extraEnv) {
        var network = Network.newNetwork();
        String voters = IntStream.rangeClosed(1, size)
                .mapToObj(id -> id + "@kafka-" + id + ":9094")
                .collect(Collectors.joining(","));
        String replicas = String.valueOf(Math.min(size, 3));
        String minIsr = String.valueOf(Math.min(size, 2));
        var nodes = IntStream.rangeClosed(1, size).mapToObj(id -> {
            var node = new KafkaContainer(IMAGE)
                    .withNetwork(network)
                    .withNetworkAliases("kafka-" + id)
                    // The container's host name is what the BROKER (inter-broker) listener advertises.
                    .withCreateContainerCmdModifier(cmd -> cmd.withHostName("kafka-" + id))
                    .withEnv("KAFKA_NODE_ID", String.valueOf(id))
                    .withEnv("KAFKA_CONTROLLER_QUORUM_VOTERS", voters)
                    .withEnv("KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR", replicas)
                    .withEnv("KAFKA_OFFSETS_TOPIC_NUM_PARTITIONS", "10")
                    .withEnv("KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR", replicas)
                    .withEnv("KAFKA_TRANSACTION_STATE_LOG_MIN_ISR", minIsr)
                    .withEnv("KAFKA_SHARE_COORDINATOR_STATE_TOPIC_REPLICATION_FACTOR", replicas)
                    .withEnv("KAFKA_SHARE_COORDINATOR_STATE_TOPIC_MIN_ISR", minIsr)
                    .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
                    .withEnv("KAFKA_LOG_RETENTION_CHECK_INTERVAL_MS", "1000")
                    .withEnv("KAFKA_LOG_CLEANER_BACKOFF_MS", "1000")
                    .withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx384m");
            extraEnv.forEach(node::withEnv);
            return node;
        }).toList();
        // The nodes wait for each other to form the controller quorum, so they must start together.
        Startables.deepStart(nodes).join();
        return new KafkaCluster(network, nodes);
    }

    /** The nodes a new client can talk to: a paused node accepts the connection and then never answers. */
    public String bootstrapServers() {
        return IntStream.rangeClosed(1, nodes.size())
                .filter(id -> !paused.contains(id))
                .mapToObj(id -> nodes.get(id - 1))
                .filter(KafkaContainer::isRunning)
                .map(KafkaContainer::getBootstrapServers)
                .collect(Collectors.joining(","));
    }

    /** SIGKILL: the node gets no chance to hand over leadership or flush anything. */
    public void kill(int nodeId) {
        var node = nodes.get(nodeId - 1);
        DockerClientFactory.instance().client().killContainerCmd(node.getContainerId()).exec();
    }

    /** Freezes the node's processes (docker pause): it stops fetching from leaders and stops heartbeating. */
    public void pause(int nodeId) {
        DockerClientFactory.instance().client().pauseContainerCmd(nodes.get(nodeId - 1).getContainerId()).exec();
        paused.add(nodeId);
    }

    public void unpause(int nodeId) {
        DockerClientFactory.instance().client().unpauseContainerCmd(nodes.get(nodeId - 1).getContainerId()).exec();
        paused.remove(nodeId);
    }

    public KafkaContainer node(int nodeId) {
        return nodes.get(nodeId - 1);
    }

    @Override
    public void close() {
        nodes.parallelStream().forEach(KafkaContainer::stop);
        network.close();
    }
}
