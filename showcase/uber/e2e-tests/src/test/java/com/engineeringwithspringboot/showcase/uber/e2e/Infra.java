package com.engineeringwithspringboot.showcase.uber.e2e;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * compose.yaml's infrastructure with its images, scripts, users and memory limits: Postgres, Kafka, the three Redis servers, and
 * Temporal on Postgres with its two setup jobs.
 */
final class Infra implements AutoCloseable {

    private static final String SECRET = "e2e-secret-0123456789";
    private static final String TEMPORAL_TOOLS = "temporalio/admin-tools:1.32.3";

    private final Network network = Network.newNetwork();

    private final PostgreSQLContainer postgres = limited(new PostgreSQLContainer("postgres:18.7-alpine")
            .withNetwork(network).withNetworkAliases("postgres")
            .withDatabaseName("postgres").withUsername("postgres").withPassword(SECRET)
            .withCommand("postgres", "-c", "max_connections=160")
            .withEnv("RIDE_DB_PASSWORD", SECRET).withEnv("TEMPORAL_DB_PASSWORD", SECRET)
            .withCopyFileToContainer(file("postgres/init.sh"), "/docker-entrypoint-initdb.d/init.sh"), 512);

    private final KafkaContainer kafka = limited(new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
            .withEnv("KAFKA_HEAP_OPTS", "-Xmx384m -Xms384m"), 768);

    private final List<GenericContainer<?>> redis = IntStream.range(0, 3).<GenericContainer<?>>mapToObj(shard ->
            limited(new GenericContainer<>("redis:8.12.1-alpine")
                    .withCommand("redis-server", "--save", "", "--appendonly", "no", "--maxmemory", "64mb", "--maxmemory-policy", "noeviction",
                            "--user", "default", "off",
                            "--user", "location", "on", ">" + SECRET, "~geo:*", "+@all", "-@admin", "-@dangerous")
                    .withExposedPorts(6379), 96)).toList();

    private final GenericContainer<?> temporalSchema = job("setup-schema.sh", Map.of("SQL_PASSWORD", SECRET)).dependsOn(postgres);

    private final GenericContainer<?> temporal = limited(new GenericContainer<>("temporalio/server:1.32.3")
            .withNetwork(network).withNetworkAliases("temporal").dependsOn(temporalSchema)
            .withEnv("DB", "postgres12").withEnv("DB_PORT", "5432").withEnv("POSTGRES_SEEDS", "postgres")
            .withEnv("POSTGRES_USER", "temporal").withEnv("POSTGRES_PWD", SECRET).withEnv("BIND_ON_IP", "0.0.0.0")
            .withEnv("NUM_HISTORY_SHARDS", "16").withEnv("LOG_LEVEL", "warn")
            .withEnv("DYNAMIC_CONFIG_FILE_PATH", "/etc/temporal/dynamicconfig.yaml")
            .withCopyFileToContainer(file("temporal/dynamicconfig.yaml"), "/etc/temporal/dynamicconfig.yaml")
            .withExposedPorts(7233).waitingFor(Wait.forListeningPort()), 512);

    private final GenericContainer<?> temporalNamespace =
            job("setup-namespace.sh", Map.of("TEMPORAL_ADDRESS", "temporal:7233", "NAMESPACE", "kerbline")).dependsOn(temporal);

    void start() {
        Startables.deepStart(Stream.concat(Stream.of(postgres, kafka, temporalNamespace), redis.stream())).join();
    }

    /** What compose.yaml tells the services about it. */
    Map<String, String> environment() {
        var env = new HashMap<String, String>();
        env.put("RIDE_DB_URL", "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/rides");
        env.put("RIDE_DB_PASSWORD", SECRET);
        env.put("KAFKA_BOOTSTRAP_SERVERS", kafka.getBootstrapServers());
        env.put("REDIS_NODES", redis.stream().map(node -> node.getHost() + ":" + node.getMappedPort(6379)).collect(Collectors.joining(",")));
        env.put("LOCATION_REDIS_PASSWORD", SECRET);
        env.put("TEMPORAL_ADDRESS", temporal.getHost() + ":" + temporal.getMappedPort(7233));
        return env;
    }

    /** Runs one of temporal/'s scripts to its end. */
    private GenericContainer<?> job(String script, Map<String, String> environment) {
        return limited(new GenericContainer<>(TEMPORAL_TOOLS).withNetwork(network).withEnv(environment)
                .withCreateContainerCmdModifier(command -> command.withEntrypoint("/bin/sh", "/" + script).withCmd(List.of()))
                .withCopyFileToContainer(file("temporal/" + script), "/" + script)
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(2))), 128);
    }

    private static MountableFile file(String path) {
        return MountableFile.forHostPath(Path.of("..").resolve(path), 0755);
    }

    private static <C extends GenericContainer<?>> C limited(C container, int megabytes) {
        container.withCreateContainerCmdModifier(command ->
                command.getHostConfig().withMemory(megabytes * 1024L * 1024).withNanoCPUs(1_000_000_000L));
        return container;
    }

    @Override
    public void close() {
        Stream.concat(Stream.of(temporalNamespace, temporal, temporalSchema, kafka, postgres), redis.stream()).parallel().forEach(GenericContainer::stop);
        network.close();
    }
}
