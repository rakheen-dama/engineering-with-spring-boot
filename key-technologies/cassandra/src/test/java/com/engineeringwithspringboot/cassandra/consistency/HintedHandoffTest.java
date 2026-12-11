package com.engineeringwithspringboot.cassandra.consistency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.support.CassandraCluster;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Ids;
import com.engineeringwithspringboot.cassandra.support.Nodes;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 5, the first line of defence: an outage shorter than the hint window. The coordinator keeps the write
 * for the down node as a hint ({@code system_views.pending_hints}) and replays it when gossip says the node is
 * back, so the node catches up with no read at all.
 */
@CassandraIntegrationTest
class HintedHandoffTest {

    @Autowired Map<String, DisplayNames> strategies;
    @Autowired Cql cql;
    @Autowired Nodes nodes;
    @Autowired CassandraCluster cluster;
    @Autowired Hints hints;

    @Test
    void aShortOutageIsCoveredByHints() {
        var names = strategies.get("read-quorum");
        long user = Ids.fresh();
        names.rename(user, "Ada", nodes.named("cassandra-1"));

        cluster.pause("cassandra-3");
        try {
            cluster.awaitDown("cassandra-3");
            names.rename(user, "Ada Lovelace", nodes.named("cassandra-1"));
            // The coordinator writes the hint to a file named after the target node.
            await("cassandra-1 holds a hint for cassandra-3").atMost(Duration.ofSeconds(30))
                    .until(() -> hints.filesFor("cassandra-1", "cassandra-3") > 0);
        } finally {
            cluster.restore(cql.session(), "cassandra-3");
        }

        await("cassandra-1 has delivered its hints").atMost(Duration.ofSeconds(60))
                .until(() -> hints.filesFor("cassandra-1", "cassandra-3") == 0);
        assertThat(hints.ownCopy(user, "cassandra-3")).as("cassandra-3's own copy, before anyone reads it")
                .contains("Ada Lovelace");
    }
}
