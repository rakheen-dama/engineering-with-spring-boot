package com.engineeringwithspringboot.cassandra;

import static org.assertj.core.api.Assertions.assertThat;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.metadata.NodeState;
import com.engineeringwithspringboot.cassandra.support.Nodes;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CassandraIntegrationTest
class CassandraApplicationTests {

    @Autowired CqlSession session;
    @Autowired Nodes nodes;

    @Test
    void theDriverReachesAllThreeNodesInTheirRacks() {
        assertThat(Nodes.names()).allSatisfy(name -> {
            var node = nodes.named(name);
            assertThat(node.getState()).as(name).isEqualTo(NodeState.UP);
            assertThat(node.getDatacenter()).isEqualTo("dc1");
        });
        assertThat(nodes.named("cassandra-1").getRack()).isEqualTo("r1");
        assertThat(nodes.named("cassandra-3").getRack()).isEqualTo("r2");
    }
}
