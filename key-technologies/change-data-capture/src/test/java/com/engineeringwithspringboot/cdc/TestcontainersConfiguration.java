package com.engineeringwithspringboot.cdc;

import java.time.Duration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The same pipeline as compose.yaml, with the same image tags, on one Docker network so that Kafka Connect
 * reaches Kafka as {@code kafka:19092} and the databases as {@code postgres} and {@code target}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean(destroyMethod = "close")
    Network network() {
        return Network.newNetwork();
    }

    /** The shop database. wal_level=logical is what lets Debezium decode the WAL into row changes. */
    @Bean
    @ServiceConnection
    PostgreSQLContainer sourcePostgres(Network network) {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"))
                .withNetwork(network).withNetworkAliases("postgres")
                .withDatabaseName("shop").withUsername("shop").withPassword("shop")
                .withCommand("postgres", "-c", "fsync=off", "-c", "wal_level=logical");
    }

    /** The second server: warehouse and shop_v2. Not a service connection: the app reads cdc.target.*. */
    @Bean
    PostgreSQLContainer targetPostgres(Network network) {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"))
                .withNetwork(network).withNetworkAliases("target")
                .withDatabaseName("warehouse").withUsername("shop").withPassword("shop")
                .withCommand("postgres", "-c", "fsync=off");
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafka(Network network) {
        return new KafkaContainer(DockerImageName.parse("apache/kafka:4.4.0"))
                .withNetwork(network)
                .withListener("kafka:19092");   // a second listener for Kafka Connect, inside the network
    }

    @Bean
    GenericContainer<?> connect(Network network, KafkaContainer kafka, PostgreSQLContainer sourcePostgres) {
        return new GenericContainer<>(DockerImageName.parse("quay.io/debezium/connect:3.7.1.Final"))
                .withNetwork(network)
                .withEnv("BOOTSTRAP_SERVERS", "kafka:19092")
                .withEnv("GROUP_ID", "ewsb-cdc")
                .withEnv("CONFIG_STORAGE_TOPIC", "connect_configs")
                .withEnv("OFFSET_STORAGE_TOPIC", "connect_offsets")
                .withEnv("STATUS_STORAGE_TOPIC", "connect_statuses")
                .withEnv("OFFSET_FLUSH_INTERVAL_MS", "1000")
                .withExposedPorts(8083)
                .waitingFor(Wait.forHttp("/connectors").forStatusCode(200).withStartupTimeout(Duration.ofMinutes(2)))
                .dependsOn(kafka, sourcePostgres);
    }

    @Bean
    @ServiceConnection
    ElasticsearchContainer elasticsearch() {
        return new ElasticsearchContainer(DockerImageName.parse("docker.elastic.co/elasticsearch/elasticsearch:9.5.6"))
                .withEnv("xpack.security.enabled", "false")
                .withEnv("action.auto_create_index", "false")
                .withEnv("cluster.routing.allocation.disk.threshold_enabled", "false")
                .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
                // Elasticsearch can take over a minute to log "started" when other modules' containers boot beside it
                // (CI full builds, 2026-12-12 and 12-14); Testcontainers' default wait is 60 s.
                .withStartupTimeout(Duration.ofMinutes(3));
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redis() {
        return new GenericContainer<>(DockerImageName.parse("redis:8.12.1-alpine")).withExposedPorts(6379);
    }

    @Bean
    DynamicPropertyRegistrar endpoints(GenericContainer<?> connect, PostgreSQLContainer targetPostgres) {
        return registry -> {
            registry.add("cdc.connect.url", () -> "http://%s:%d".formatted(connect.getHost(), connect.getMappedPort(8083)));
            registry.add("cdc.target.host", targetPostgres::getHost);
            registry.add("cdc.target.port", () -> targetPostgres.getMappedPort(5432));
        };
    }
}
