package com.engineeringwithspringboot.flink;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.flink.cluster.FlinkCluster;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@FlinkIntegrationTest
class FlinkApplicationTests {

    @Autowired FlinkCluster cluster;

    @Test
    void embeddedClusterServesItsRestApi() {
        assertThat(cluster.restAddress()).isNotNull();
    }
}
