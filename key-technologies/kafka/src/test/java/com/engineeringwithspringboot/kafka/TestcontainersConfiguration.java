package com.engineeringwithspringboot.kafka;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Same image tags as compose.yaml: a three-node Kafka cluster and Postgres. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean(destroyMethod = "close")
    KafkaCluster kafkaCluster() {
        return KafkaCluster.start(3);
    }

    @Bean
    DynamicPropertyRegistrar kafkaBootstrap(KafkaCluster cluster) {
        return registry -> registry.add("spring.kafka.bootstrap-servers", cluster::bootstrapServers);
    }

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
    }
}
