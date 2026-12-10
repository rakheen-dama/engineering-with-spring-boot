package com.engineeringwithspringboot.apigateway.support;

import static com.engineeringwithspringboot.apigateway.TestcontainersConfiguration.NGINX;

import com.github.dockerjava.api.model.Network.Ipam;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * What sits in front of the gateways in episodes 4-5, in containers: nginx ({@code nginx/nginx.conf},
 * with its upstream pointed at the gateways the test started) on an "office" Docker network, and a
 * workstation on that network. Docker hands office containers addresses from the upper half of the
 * network's /24 only ({@link #office()}); a request from the test JVM reaches nginx from outside that
 * range. Started once per JVM. The /24 is picked at random, so a run never collides with the network
 * of a run whose containers Ryuk has not removed yet.
 */
public final class Edge {

    private static final int THIRD_OCTET = ThreadLocalRandom.current().nextInt(1, 255);
    private static final String SUBNET = "10.77.%d.0/24".formatted(THIRD_OCTET);
    private static final String OFFICE = "10.77.%d.128/25".formatted(THIRD_OCTET);

    private static final Network OFFICE_NETWORK = Network.builder()
            .createNetworkCmdModifier(cmd -> cmd.withIpam(new Ipam().withConfig(new Ipam.Config()
                    .withSubnet(SUBNET)
                    .withIpRange(OFFICE)
                    .withGateway("10.77.%d.1".formatted(THIRD_OCTET)))))
            .build();

    /** The office's addresses: containers on the office network get theirs from here. */
    public static String office() {
        return OFFICE;
    }

    /** An office address no container has: what an outsider pretends to be. */
    public static String officeAddressNobodyHas() {
        return "10.77.%d.250".formatted(THIRD_OCTET);
    }

    private static final Map<List<Integer>, GenericContainer<?>> LOAD_BALANCERS = new ConcurrentHashMap<>();
    private static volatile GenericContainer<?> workstation;

    private Edge() {
    }

    /** nginx round-robining over the gateways on these host ports. */
    public static URI loadBalancer(List<Integer> gatewayPorts) {
        var nginx = LOAD_BALANCERS.computeIfAbsent(List.copyOf(gatewayPorts), Edge::startNginx);
        return URI.create("http://%s:%d".formatted(nginx.getHost(), nginx.getMappedPort(80)));
    }

    /**
     * {@code wget} from a machine inside the office, through the nginx in front of {@code gatewayPort}.
     * Returns the HTTP status.
     */
    public static int getFromOffice(int gatewayPort, String pathAndQuery) {
        var nginx = LOAD_BALANCERS.computeIfAbsent(List.of(gatewayPort), Edge::startNginx);
        var alias = nginx.getNetworkAliases().getLast();
        try {
            ExecResult result = workstation().execInContainer(
                    "wget", "-S", "-q", "-O", "/dev/null", "http://" + alias + pathAndQuery);
            var status = result.getStderr().lines()
                    .filter(line -> line.strip().startsWith("HTTP/1.1 "))
                    .reduce((first, last) -> last)
                    .orElseThrow(() -> new IllegalStateException("no HTTP status in: " + result));
            return Integer.parseInt(status.strip().split(" ")[1]);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static GenericContainer<?> startNginx(List<Integer> gatewayPorts) {
        gatewayPorts.forEach(Testcontainers::exposeHostPorts);
        var upstream = gatewayPorts.stream()
                .map(port -> "        server host.testcontainers.internal:" + port + ";")
                .collect(Collectors.joining("\n"));
        var conf = read("nginx/nginx.conf").replaceAll("(?m)^\\s*server host\\.docker\\.internal:\\d+;\\n?", "")
                .replace("upstream gateways {", "upstream gateways {\n" + upstream);
        if (!conf.contains("host.testcontainers.internal")) throw new IllegalStateException("upstream not rewritten:\n" + conf);
        var alias = "lb-" + gatewayPorts.stream().map(String::valueOf).collect(Collectors.joining("-"));
        var nginx = new GenericContainer<>(NGINX)
                .withNetwork(OFFICE_NETWORK)
                .withNetworkAliases(alias)
                .withCopyToContainer(Transferable.of(conf), "/etc/nginx/nginx.conf")
                .withExposedPorts(80)
                .waitingFor(Wait.forListeningPort());
        nginx.start();
        return nginx;
    }

    private static synchronized GenericContainer<?> workstation() {
        if (workstation == null) {
            var container = new GenericContainer<>(NGINX).withNetwork(OFFICE_NETWORK).withCommand("sleep", "infinity");
            container.start();
            workstation = container;
        }
        return workstation;
    }

    private static String read(String file) {
        try {
            return Files.readString(Path.of(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
