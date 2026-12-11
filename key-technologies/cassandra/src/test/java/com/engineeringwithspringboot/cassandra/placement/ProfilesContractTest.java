package com.engineeringwithspringboot.cassandra.placement;

import static org.assertj.core.api.Assertions.assertThat;

import com.datastax.oss.driver.api.core.metadata.Node;
import com.datastax.oss.driver.api.core.AllNodesFailedException;
import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.support.CassandraCluster;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Ids;
import com.engineeringwithspringboot.cassandra.support.Nodes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 3: every profile keeps a copy in each rack, so losing a whole rack loses no profile. Racks: cassandra-1
 * and cassandra-2 in r1, cassandra-3 in r2.
 */
@CassandraIntegrationTest
public abstract class ProfilesContractTest {

    static final int USERS = 200;

    @Autowired Map<String, Profiles> strategies;
    @Autowired Cql cql;
    @Autowired Nodes nodes;
    @Autowired CassandraCluster cluster;

    protected abstract String strategy();

    Profiles profiles() {
        return strategies.get(strategy());
    }

    List<Long> saveUsers() {
        var users = new ArrayList<Long>();
        for (int i = 0; i < USERS; i++) {
            long user = Ids.fresh();
            profiles().save(user, "user " + i);
            users.add(user);
        }
        return users;
    }

    @Test
    void everyProfileHasACopyInEachRack() {
        var users = saveUsers();
        var oneRackOnly = users.stream()
                .filter(user -> profiles().replicas(user).stream().map(Node::getRack).distinct().count() == 1)
                .toList();
        var layouts = users.stream().collect(Collectors.groupingBy(
                user -> profiles().replicas(user).stream().map(Nodes::nameOf).sorted().toList(), Collectors.counting()));
        assertThat(oneRackOnly.size())
                .as("profiles whose two copies are both in one rack, of %d (copies per node pair: %s)", USERS, layouts)
                .isZero();
    }

    @Test
    void everyProfileIsReadableWithRackR1Down() {
        var users = saveUsers();
        var unreadable = new ArrayList<String>();
        cluster.pause("cassandra-1");
        cluster.pause("cassandra-2");
        try {
            cluster.awaitSeenDown("cassandra-3", "cassandra-1");
            cluster.awaitSeenDown("cassandra-3", "cassandra-2");
            var survivor = nodes.named("cassandra-3");
            for (long user : users) {
                try {
                    assertThat(profiles().find(user, survivor)).isPresent();
                } catch (AllNodesFailedException e) {
                    // setNode leaves the driver one node to try; Cassandra's answer is inside.
                    unreadable.add(e.getAllErrors().values().iterator().next().getFirst().getMessage());
                }
            }
        } finally {
            cluster.restore(cql.session(), "cassandra-1", "cassandra-2");
        }
        assertThat(unreadable.size())
                .as("profiles that couldn't be read at ONE through cassandra-3 with rack r1 (cassandra-1, cassandra-2)"
                        + " paused, of %d. Cassandra said: %s", USERS, unreadable.stream().distinct().toList())
                .isZero();
    }
}
