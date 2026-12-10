package com.engineeringwithspringboot.apigateway;

import com.engineeringwithspringboot.apigateway.support.Edge;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** Same image tags as compose.yaml. nginx is started per test need by {@link Edge}. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName REDIS = DockerImageName.parse("redis:8.12.1-alpine");
    public static final DockerImageName NGINX = DockerImageName.parse("nginx:1.30.9-alpine");

    @Bean
    GenericContainer<?> redis() {
        return new GenericContainer<>(REDIS).withExposedPorts(6379);
    }

    @Bean
    DynamicPropertyRegistrar testEndpoints(GenericContainer<?> redis) {
        return registry -> {
            registry.add("ewsb.redis.uri", () -> "redis://%s:%d".formatted(redis.getHost(), redis.getMappedPort(6379)));
            // Episode 4: the admin API answers the office network the test picked.
            registry.add("ewsb.admin.allowed-networks", Edge::office);
        };
    }
}
