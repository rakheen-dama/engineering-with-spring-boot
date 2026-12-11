package com.engineeringwithspringboot.dynamodb;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/** Same image tag and flags as compose.yaml. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName DYNAMODB_LOCAL = DockerImageName.parse("amazon/dynamodb-local:3.3.2");

    @Bean
    GenericContainer<?> dynamoDbLocal() {
        return new GenericContainer<>(DYNAMODB_LOCAL)
                .withCommand("-jar", "DynamoDBLocal.jar", "-inMemory", "-sharedDb", "-disableTelemetry")
                .withExposedPorts(8000)
                .waitingFor(Wait.forListeningPort());
    }

    @Bean
    DynamicPropertyRegistrar dynamoDbEndpoint(GenericContainer<?> dynamoDbLocal) {
        return registry -> registry.add("ewsb.dynamodb.endpoint",
                () -> "http://%s:%d".formatted(dynamoDbLocal.getHost(), dynamoDbLocal.getMappedPort(8000)));
    }
}
