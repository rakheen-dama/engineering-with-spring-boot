package com.engineeringwithspringboot.blobstorage;

import com.engineeringwithspringboot.blobstorage.storage.StorageProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgres() {
        return new PostgreSQLContainer<>(DockerImageName.parse("postgres:18-alpine"));
    }

    @Bean
    GenericContainer<?> minio() {
        return new GenericContainer<>(DockerImageName.parse("minio/minio:latest"))
                .withCommand("server", "/data")
                .withExposedPorts(9000)
                .withEnv("MINIO_ROOT_USER", "minioadmin")
                .withEnv("MINIO_ROOT_PASSWORD", "minioadmin");
    }

    @Bean
    @Primary
    StorageProperties storageProperties(GenericContainer<?> minio) {
        return new StorageProperties(
                "http://" + minio.getHost() + ":" + minio.getMappedPort(9000),
                "us-east-1",
                "test-files",
                "minioadmin",
                "minioadmin");
    }
}
