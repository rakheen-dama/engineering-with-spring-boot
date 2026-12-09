package com.engineeringwithspringboot.redis.cluster;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RedisIntegrationTest
public abstract class JobQueueContractTest {

    @Autowired Map<String, JobQueue> strategies;
    @Autowired RedisAdvancedClusterCommands<String, String> cluster;
    @Autowired ClusterNodes nodes;

    protected abstract String strategy();

    @BeforeEach
    void clean() {
        nodes.flushAll();
    }

    @Test
    void claimingMovesAJobToInFlightAtomically() {
        var queue = strategies.get(strategy());
        queue.push("job-1");

        assertThat(cluster.clusterKeyslot(queue.inflightKey()))
                .as("CLUSTER KEYSLOT of %s and %s", queue.pendingKey(), queue.inflightKey())
                .isEqualTo(cluster.clusterKeyslot(queue.pendingKey()));
        assertThat(queue.claim()).isEqualTo("job-1");
        assertThat(cluster.lrange(queue.inflightKey(), 0, -1)).containsExactly("job-1");
    }
}
