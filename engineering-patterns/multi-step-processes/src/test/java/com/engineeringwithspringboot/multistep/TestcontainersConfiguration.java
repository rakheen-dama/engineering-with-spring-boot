package com.engineeringwithspringboot.multistep;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Real Postgres, Kafka and a Temporal dev server. No mocks for the things that fail. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"))
                // Episode 11: logical decoding for Debezium. (This replaces the default command, so keep fsync=off.)
                .withCommand("postgres", "-c", "fsync=off", "-c", "wal_level=logical");
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafka() {
        return new KafkaContainer(DockerImageName.parse("apache/kafka:4.2.2"));
    }

    @Bean
    GenericContainer<?> temporalServer() {
        return new GenericContainer<>(DockerImageName.parse("temporalio/temporal:1.10.1"))
                .withCommand("server", "start-dev", "--ip", "0.0.0.0")
                .withExposedPorts(7233)
                .waitingFor(Wait.forLogMessage(".*Temporal Server:.*", 1));
    }

    @Bean
    DynamicPropertyRegistrar temporalTarget(GenericContainer<?> temporalServer) {
        return registry -> registry.add("multistep.temporal.target",
                () -> temporalServer.getHost() + ":" + temporalServer.getMappedPort(7233));
    }
}
