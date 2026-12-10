package com.engineeringwithspringboot.vectordatabases;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.qdrant.QdrantContainer;
import org.testcontainers.utility.DockerImageName;

/** The same images, database and settings as compose.yaml. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName PGVECTOR =
            DockerImageName.parse("pgvector/pgvector:1.0.0-pg18").asCompatibleSubstituteFor("postgres");

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(PGVECTOR)
                .withDatabaseName("vectors").withUsername("vectors").withPassword("vectors")
                .withSharedMemorySize(1024L * 1024 * 1024)
                .withCommand("postgres", "-c", "maintenance_work_mem=512MB");
    }

    public static final DockerImageName QDRANT = DockerImageName.parse("qdrant/qdrant:v1.20.3");

    @Bean
    QdrantContainer qdrantContainer() {
        return new QdrantContainer(QDRANT).withEnv("QDRANT__SERVICE__HARDWARE_REPORTING", "true");
    }

    /** No service connection exists for Qdrant: point the app's own properties at the container. */
    @Bean
    DynamicPropertyRegistrar qdrantProperties(QdrantContainer qdrant) {
        return registry -> {
            registry.add("ewsb.qdrant.host", qdrant::getHost);
            registry.add("ewsb.qdrant.grpc-port", () -> qdrant.getMappedPort(6334));
        };
    }
}
