package com.engineeringwithspringboot.consistenthashing;

import com.engineeringwithspringboot.consistenthashing.support.CacheNodeContainers;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.utility.DockerImageName;

/** Same image tag and settings as compose.yaml. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName REDIS = DockerImageName.parse("redis:8.12.1-alpine");

    @Bean
    CacheNodeContainers cacheNodeContainers() {
        return new CacheNodeContainers(REDIS, 6);
    }

    @Bean
    DynamicPropertyRegistrar nodeEndpoints(CacheNodeContainers containers) {
        return registry -> {
            for (int i = 0; i < containers.count(); i++) {
                int index = i;
                registry.add("ewsb.nodes[" + i + "]", () -> containers.uri(index));
            }
        };
    }
}
