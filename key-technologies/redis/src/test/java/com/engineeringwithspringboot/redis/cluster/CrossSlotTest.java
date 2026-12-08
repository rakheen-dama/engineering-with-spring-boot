package com.engineeringwithspringboot.redis.cluster;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What Redis Cluster reports about key placement: the slot of each key, and its refusal across slots. */
@RedisIntegrationTest
class CrossSlotTest {

    @Autowired Map<String, JobQueue> queues;
    @Autowired RedisAdvancedClusterCommands<String, String> cluster;
    @Autowired ClusterNodes nodes;

    @Test
    void onlyTheHashTagIsHashed() {
        assertThat(cluster.clusterKeyslot("queue:pending")).isNotEqualTo(cluster.clusterKeyslot("queue:inflight"));
        assertThat(cluster.clusterKeyslot("{queue}:pending"))
                .isEqualTo(cluster.clusterKeyslot("{queue}:inflight"))
                .isEqualTo(cluster.clusterKeyslot("queue"));
    }

    @Test
    void redisRefusesOneCommandAcrossTwoSlots() {
        nodes.flushAll();
        var untagged = queues.get("untagged");
        untagged.push("job-1");
        assertThatThrownBy(untagged::claim)
                .isInstanceOf(RedisCommandExecutionException.class)
                .hasMessageStartingWith("CROSSSLOT");
    }
}
