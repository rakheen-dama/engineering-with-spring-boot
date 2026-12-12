package com.engineeringwithspringboot.cassandra.consistency;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.ONE;

import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import com.engineeringwithspringboot.cassandra.support.CassandraCluster;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Nodes;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** What one node holds: its pending hints, and its own copy of a display name. */
@Component
class Hints {

    private final Cql cql;
    private final Nodes nodes;
    private final CassandraCluster cluster;

    Hints(Cql cql, Nodes nodes, CassandraCluster cluster) {
        this.cql = cql;
        this.nodes = nodes;
        this.cluster = cluster;
    }

    /**
     * Hint files {@code holder} keeps for {@code target}: {@code hints/<target's host id>-<time>-<version>.hints}.
     * Read from the directory itself: {@code system_views.pending_hints} and {@code nodetool listpendinghints}
     * list only finished files, not the one still being written, which is where a short outage's hints are.
     */
    long filesFor(String holder, String target) {
        var hostId = nodes.named(target).getHostId();
        return cluster.exec(holder, "ls", "/var/lib/cassandra/hints").lines()
                .filter(f -> f.startsWith(hostId + "-") && f.endsWith(".hints"))
                .count();
    }

    /**
     * The node's own copy: a ONE read coordinated by the node itself. With {@code dynamic_snitch: false} a
     * coordinator that is a replica reads itself first, and a ONE read compares nothing, so it repairs nothing.
     */
    Optional<String> ownCopy(long userId, String node) {
        return Optional.ofNullable(cql.execute(SimpleStatement.newInstance(
                                "SELECT name FROM accounts.display_names WHERE user_id = ?", userId)
                        .setConsistencyLevel(ONE).setNode(nodes.named(node))).one())
                .map(row -> row.getString("name"));
    }
}
