package com.engineeringwithspringboot.cassandra.consistency;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.support.CassandraCluster;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Ids;
import com.engineeringwithspringboot.cassandra.support.Nodes;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 4: after a rename, a read through any coordinator returns the new name, even though one node missed
 * the write. cassandra-3 is paused while the user is renamed, and hinted handoff is off on every node (a test-only
 * knob), so cassandra-3 comes back with the old name and keeps it: a replica that missed a write, as after an
 * outage longer than the hint window (episode 5).
 */
@CassandraIntegrationTest
public abstract class TunableConsistencyContractTest {

    @Autowired Map<String, DisplayNames> strategies;
    @Autowired Cql cql;
    @Autowired Nodes nodes;
    @Autowired CassandraCluster cluster;

    protected abstract String strategy();

    DisplayNames names() {
        return strategies.get(strategy());
    }

    @Test
    void aReadThroughAnyNodeReturnsTheLatestName() {
        long user = Ids.fresh();
        names().rename(user, "Ada", nodes.named("cassandra-1"));

        Nodes.names().forEach(node -> cluster.nodetool(node, "disablehandoff"));
        try {
            cluster.pause("cassandra-3");
            try {
                cluster.awaitSeenDown("cassandra-1", "cassandra-3");
                names().rename(user, "Ada Lovelace", nodes.named("cassandra-1"));
            } finally {
                cluster.restore(cql.session(), "cassandra-3");
            }

            var read = new LinkedHashMap<String, Optional<String>>();
            for (var via : Nodes.names()) read.put(via, names().name(user, nodes.named(via)));

            assertThat(read)
                    .as("the name read through each coordinator, after renaming Ada to Ada Lovelace while cassandra-3"
                            + " was down")
                    .allSatisfy((via, name) -> assertThat(name).as("via " + via).contains("Ada Lovelace"));
        } finally {
            Nodes.names().forEach(node -> cluster.nodetool(node, "enablehandoff"));
        }
    }
}
