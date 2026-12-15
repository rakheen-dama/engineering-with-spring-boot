package com.engineeringwithspringboot.ml.featureengineering;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** The online store: same image tag as compose.yaml. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName REDIS = DockerImageName.parse("redis:8.12.1-alpine");

    @Bean
    GenericContainer<?> redisContainer() {
        return new GenericContainer<>(REDIS).withExposedPorts(6379);
    }

    @Bean
    DynamicPropertyRegistrar redisEndpoint(GenericContainer<?> redisContainer) {
        return registry -> registry.add("ewsb.redis",
                () -> "redis://%s:%d".formatted(redisContainer.getHost(), redisContainer.getMappedPort(6379)));
    }
}
