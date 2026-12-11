package com.engineeringwithspringboot.consistenthashing;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@ConsistentHashingTest
class ConsistentHashingApplicationTests {

    @Autowired
    CacheNodes nodes;

    @Test
    void everyNodeAnswers() {
        assertThat(nodes.names()).containsExactly("node-1", "node-2", "node-3", "node-4", "node-5", "node-6");
        nodes.names().forEach(node -> assertThat(nodes.redis(node).ping()).isEqualTo("PONG"));
    }
}
