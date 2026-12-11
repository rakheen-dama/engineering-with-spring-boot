package com.engineeringwithspringboot.cassandra.consistency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.datastax.oss.driver.api.core.AllNodesFailedException;
import com.engineeringwithspringboot.cassandra.support.Ids;
import org.junit.jupiter.api.Test;

class QuorumTest extends TunableConsistencyContractTest {

    @Override
    protected String strategy() {
        return "quorum";
    }

    /** The price of QUORUM: with two of the three copies down, Cassandra refuses, where ONE would still answer. */
    @Test
    void refusesWithTwoOfThreeNodesDown() {
        long user = Ids.fresh();
        names().rename(user, "Grace", nodes.named("cassandra-1"));
        cluster.pause("cassandra-2");
        cluster.pause("cassandra-3");
        try {
            cluster.awaitSeenDown("cassandra-1", "cassandra-2");
            cluster.awaitSeenDown("cassandra-1", "cassandra-3");
            var survivor = nodes.named("cassandra-1");

            assertThatThrownBy(() -> names().name(user, survivor))
                    .isInstanceOf(AllNodesFailedException.class)
                    .hasMessageContaining("Not enough replicas available for query at consistency QUORUM (2 required but only 1 alive)");
            assertThat(strategies.get("one").name(user, survivor)).as("the same read at ONE").contains("Grace");
        } finally {
            cluster.restore(cql.session(), "cassandra-2", "cassandra-3");
        }
    }
}
