package com.engineeringwithspringboot.cassandra.support;

import static org.awaitility.Awaitility.await;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.IOException;
import java.math.BigInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.awaitility.core.ConditionTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startable;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.DockerImageName;

/**
 * The three nodes compose.yaml starts, with the same image, racks and settings, started side by side (all three
 * are seeds, so none bootstraps). Each node serves CQL on its own port and announces {@code 127.0.0.1:<port>};
 * Testcontainers publishes those ports on random host ports, which {@link PortMapTranslator} maps back.
 *
 * <p>Test-only levers: {@link #pause} ({@code docker pause}: the node stops answering and gossip convicts it),
 * {@link #nodetool}, and waits on what a node's gossip says about another.
 */
public class CassandraCluster implements Startable {

    public static final DockerImageName IMAGE = DockerImageName.parse("cassandra:5.0.9");
    public static final List<String> RACKS = List.of("r1", "r1", "r2");

    private final Network network = Network.newNetwork();
    private final List<GenericContainer<?>> nodes = new ArrayList<>();

    public CassandraCluster() {
        for (int i = 0; i < Nodes.COUNT; i++) {
            int port = cqlPort(i);
            nodes.add(new GenericContainer<>(IMAGE)
                    .withNetwork(network)
                    .withNetworkAliases(Nodes.names().get(i))
                    .withEnv(Map.of(
                            "CASSANDRA_CLUSTER_NAME", "ewsb",
                            "CASSANDRA_SEEDS", String.join(",", Nodes.names()),
                            "CASSANDRA_ENDPOINT_SNITCH", "GossipingPropertyFileSnitch",
                            "CASSANDRA_DC", "dc1",
                            "CASSANDRA_RACK", RACKS.get(i),
                            "CASSANDRA_NUM_TOKENS", "16",
                            "CASSANDRA_BROADCAST_RPC_ADDRESS", "127.0.0.1",
                            "MAX_HEAP_SIZE", "512M",
                            "HEAP_NEWSIZE", "128M"))
                    // As compose.yaml: see the comment there for each option.
                    .withEnv("JVM_EXTRA_OPTS", String.join(" ",
                            "-Dcassandra.native_transport_port=" + port,
                            "-Dcassandra.initial_token=" + tokens(i),
                            "-Dcassandra.skip_wait_for_gossip_to_settle=0",
                            "-Dcassandra.config.allow_system_properties=true",
                            "-Dcassandra.settings.dynamic_snitch=false",
                            "-Dcassandra.settings.max_hint_window=20s"))
                    .withExposedPorts(port)
                    .waitingFor(Wait.forLogMessage(".*Starting listening for CQL clients.*", 1)
                            .withStartupTimeout(Duration.ofMinutes(4))));
        }
    }

    /** The node's 16 vnode tokens, interleaved with the other nodes' (compose.yaml explains why they're given). */
    static String tokens(int index) {
        var step = BigInteger.TWO.pow(64).divide(BigInteger.valueOf(48));
        var min = BigInteger.TWO.pow(63).negate();
        return IntStream.iterate(index, j -> j < 48, j -> j + Nodes.COUNT)
                .mapToObj(j -> min.add(step.multiply(BigInteger.valueOf(j))).toString())
                .collect(Collectors.joining(","));
    }

    public static int cqlPort(int index) {
        return Nodes.FIRST_CQL_PORT + index;
    }

    public String host() {
        return nodes.getFirst().getHost();
    }

    public int mappedCqlPort(int index) {
        return nodes.get(index).getMappedPort(cqlPort(index));
    }

    /** The node's address on the Docker network: how the other nodes (and nodetool status) know it. */
    public String internalAddress(int index) {
        return nodes.get(index).getContainerInfo().getNetworkSettings().getNetworks().values().iterator().next()
                .getIpAddress();
    }

    public static int index(String name) {
        return Nodes.names().indexOf(name);
    }

    /** {@code docker pause}: the process stops; to the other nodes it is down, not gone. */
    public void pause(String name) {
        DockerClientFactory.instance().client().pauseContainerCmd(nodes.get(index(name)).getContainerId()).exec();
    }

    public void unpause(String name) {
        DockerClientFactory.instance().client().unpauseContainerCmd(nodes.get(index(name)).getContainerId()).exec();
    }

    public String nodetool(String name, String... args) {
        var command = new ArrayList<String>(List.of("nodetool"));
        command.addAll(Arrays.asList(args));
        return exec(name, command.toArray(String[]::new));
    }

    /** Runs a command in the node's container and returns its output; fails if it exits non-zero. */
    public String exec(String name, String... command) {
        try {
            var result = nodes.get(index(name)).execInContainer(command);
            if (result.getExitCode() != 0) {
                throw new IllegalStateException(String.join(" ", command) + " on " + name + ": "
                        + result.getStderr() + result.getStdout());
            }
            return result.getStdout();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** What {@code observer}'s gossip and failure detector say about {@code node}: "UN" (up, normal), "DN" (down). */
    public String status(String observer, String node) {
        var address = internalAddress(index(node));
        return nodetool(observer, "status").lines()
                .filter(line -> line.matches("^[UD][NLJM]\\s+" + address.replace(".", "\\.") + "\\s.*"))
                .map(line -> line.substring(0, 2))
                .findFirst().orElse("?");
    }

    /** Waits until {@code observer}'s failure detector has convicted {@code node} (DN in its nodetool status). */
    public void awaitSeenDown(String observer, String node) {
        await("%s sees %s down".formatted(observer, node)).atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(500)).until(() -> status(observer, node).equals("DN"));
    }

    /** Waits until every node that is not {@code node} has convicted it. */
    public void awaitDown(String node) {
        for (var observer : Nodes.names()) {
            if (!observer.equals(node)) awaitSeenDown(observer, node);
        }
    }

    /** Nodes paused for a test; closing it restores every one that was paused, even if a later pause failed. */
    public final class Outage implements AutoCloseable {

        private final CqlSession session;
        private final List<String> paused = new ArrayList<>();

        private Outage(CqlSession session) {
            this.session = session;
        }

        @Override
        public void close() {
            restore(session, paused.toArray(String[]::new));
        }
    }

    /** Pauses the nodes one by one; use it in try-with-resources so the cluster is whole again afterwards. */
    public Outage outage(CqlSession session, String... names) {
        var outage = new Outage(session);
        try {
            for (var name : names) {
                pause(name);
                outage.paused.add(name);
            }
        } catch (RuntimeException e) {
            outage.close();
            throw e;
        }
        return outage;
    }

    /**
     * Ends an outage: unpauses the nodes, then waits until every node sees every node up and the driver answers
     * through each node, three times in a row, so the next test starts whole. A connection opened before the pause
     * can fail on its first use afterwards ("Unexpected error on channel"); the driver then replaces it, but only
     * retries idempotent requests, so the probes, not a test's writes, are what run into it.
     */
    public void restore(CqlSession session, String... paused) {
        for (var name : paused) unpause(name);
        awaitAllUp();
        for (var node : session.getMetadata().getNodes().values()) {
            var inARow = new AtomicInteger();
            await("the driver answers through " + node.getEndPoint()).atMost(Duration.ofSeconds(60))
                    .pollInterval(Duration.ofMillis(200)).ignoreExceptions()
                    .until(() -> {
                        try {
                            session.execute(SimpleStatement.newInstance("SELECT release_version FROM system.local")
                                    .setNode(node));
                            return inARow.incrementAndGet() >= 3;
                        } catch (RuntimeException e) {
                            inARow.set(0);
                            throw e;
                        }
                    });
        }
    }

    /** Waits until every node sees every node up (UN); on a timeout, says what each node saw. */
    public void awaitAllUp() {
        try {
            await("every node sees every node up").atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofSeconds(1))
                    .until(() -> Nodes.names().stream().allMatch(observer -> Nodes.names().stream()
                            .allMatch(node -> status(observer, node).equals("UN"))));
        } catch (ConditionTimeoutException e) {
            var seen = new StringBuilder();
            for (int i = 0; i < nodes.size(); i++) {
                var name = Nodes.names().get(i);
                seen.append("\n--- ").append(name).append(" (").append(internalAddress(i)).append(")\n")
                        .append(nodetool(name, "status"))
                        .append(nodes.get(i).getLogs().lines()
                                .filter(l -> l.contains("Seed") || l.contains("seed") || l.contains("state jump")
                                        || l.contains("is now") || l.contains("ERROR") || l.contains("WARN"))
                                .limit(40).reduce("", (a, b) -> a + b + "\n"));
            }
            throw new IllegalStateException("The cluster didn't come up whole:" + seen, e);
        }
    }

    @Override
    public void start() {
        Startables.deepStart(nodes).join();
        awaitAllUp();
    }

    @Override
    public void stop() {
        nodes.forEach(GenericContainer::stop);
        network.close();
    }
}
