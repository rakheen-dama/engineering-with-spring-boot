package com.engineeringwithspringboot.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaAdmin;

@KafkaIntegrationTest
class KafkaApplicationTests {

    @Autowired
    KafkaAdmin kafkaAdmin;

    @Test
    void connectsToAThreeNodeCluster() throws Exception {
        try (var admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
            assertThat(admin.describeCluster().nodes().get()).hasSize(3);
            var features = admin.describeFeatures().featureMetadata().get().finalizedFeatures();
            // Episode 8: share groups with dead-letter queues need share.version 2 (on by default in 4.4).
            assertThat(features.get("share.version").maxVersionLevel()).isEqualTo((short) 2);
        }
    }
}
