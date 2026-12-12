package com.engineeringwithspringboot.cassandra.support;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.metadata.Node;
import java.util.List;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

/**
 * The three nodes by name, as compose.yaml names them. Each announces 127.0.0.1 and its own CQL port
 * ({@code broadcast_rpc_address}, {@code native_transport_port}), so the port in the driver's
 * {@link Node#getBroadcastRpcAddress()} says which node it is: 9043 is cassandra-1, 9044 cassandra-2, 9045
 * cassandra-3. Any node can coordinate any request; {@code Statement.setNode(nodes.named("cassandra-3"))} picks one.
 */
@Component
public class Nodes {

    public static final int FIRST_CQL_PORT = 9043;
    public static final int COUNT = 3;

    private final CqlSession session;

    public Nodes(CqlSession session) {
        this.session = session;
    }

    public static List<String> names() {
        return IntStream.rangeClosed(1, COUNT).mapToObj(i -> "cassandra-" + i).toList();
    }

    public Node named(String name) {
        int index = names().indexOf(name);
        if (index < 0) throw new IllegalArgumentException("Unknown node: " + name + " (try one of " + names() + ")");
        return session.getMetadata().getNodes().values().stream()
                .filter(node -> node.getBroadcastRpcAddress().map(a -> a.getPort() == FIRST_CQL_PORT + index).orElse(false))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("The driver doesn't know " + name + " yet"));
    }

    public static String nameOf(Node node) {
        int port = node.getBroadcastRpcAddress().orElseThrow().getPort();
        return names().get(port - FIRST_CQL_PORT);
    }
}
