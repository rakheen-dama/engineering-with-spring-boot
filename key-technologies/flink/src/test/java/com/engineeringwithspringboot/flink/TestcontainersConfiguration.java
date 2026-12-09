package com.engineeringwithspringboot.flink;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Same image tags as compose.yaml. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
    }

    @Bean
    KafkaContainer kafka() {
        return new KafkaContainer(DockerImageName.parse("apache/kafka:4.2.2"));
    }

    /** No Spring Kafka in this module, so no Kafka service connection: hand Flink the address. */
    @Bean
    DynamicPropertyRegistrar kafkaBootstrap(KafkaContainer kafka) {
        return registry -> registry.add("ewsb.flink.kafka-bootstrap", kafka::getBootstrapServers);
    }
}
