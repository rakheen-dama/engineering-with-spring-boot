package com.engineeringwithspringboot.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RedisIntegrationTest
class RedisApplicationTests {

    @Autowired RedisCommands<String, String> redis;
    @Autowired RedisAdvancedClusterCommands<String, String> cluster;

    @Test
    void connectsToTheSameVersionAsCompose() {
        assertThat(RedisInfo.read(redis, "server").get("redis_version")).isEqualTo("8.12.1");
    }

    @Test
    void theClusterHasThreePrimariesCoveringEverySlot() {
        assertThat(cluster.clusterInfo()).contains("cluster_state:ok", "cluster_slots_assigned:16384", "cluster_size:3");
    }
}
