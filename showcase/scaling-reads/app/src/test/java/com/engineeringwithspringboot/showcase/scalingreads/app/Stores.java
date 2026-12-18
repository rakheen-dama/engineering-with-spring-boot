package com.engineeringwithspringboot.showcase.scalingreads.app;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.LinkedHashMap;
import java.util.Map;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Postgres and Redis as compose.yaml runs them: the same images and settings, the real init script and its real user.
 * Tests that break one use a pair of their own; everybody else shares one.
 */
public final class Stores {

    private static final String PASSWORD = "secret";
    private static Stores shared;

    public final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-alpine")
            .withUsername("postgres").withPassword(PASSWORD).withDatabaseName("postgres")
            .withEnv("THISTLEWICK_DB_PASSWORD", PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath("../postgres/init.sh", 0755), "/docker-entrypoint-initdb.d/init.sh")
            .withCommand("postgres", "-c", "max_connections=100", "-c", "shared_preload_libraries=pg_stat_statements");
    public final GenericContainer<?> redis;
    private final int redisPort = freePort();

    private Stores() {
        // On a port of our choosing: a container that is killed and started again gets a new one otherwise.
        redis = new GenericContainer<>("redis:8.12.1-alpine")
                .withCommand("redis-server", "--requirepass", PASSWORD, "--save", "", "--appendonly", "no",
                        "--maxmemory", "64mb", "--maxmemory-policy", "allkeys-lru")
                .withExposedPorts(6379)
                .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                        .withPortBindings(new PortBinding(Ports.Binding.bindPort(redisPort), new ExposedPort(6379))))
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
        Startables.deepStart(postgres, redis).join();
    }

    /** One pair for every class that leaves it running. */
    public static synchronized Stores shared() {
        if (shared == null) {
            shared = new Stores();
        }
        return shared;
    }

    public static Stores own() {
        return new Stores();
    }

    public Map<String, Object> properties() {
        var properties = new LinkedHashMap<String, Object>();
        properties.put("THISTLEWICK_DB_URL", "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/thistlewick");
        properties.put("THISTLEWICK_DB_PASSWORD", PASSWORD);
        properties.put("REDIS_HOST", redis.getHost());
        properties.put("REDIS_PORT", redisPort);
        properties.put("REDIS_PASSWORD", PASSWORD);
        properties.put("PORT", 0);
        properties.put("MANAGEMENT_PORT", 0);
        properties.put("LOG_FORMAT", "");
        properties.put("management.tracing.export.enabled", false);
        return properties;
    }

    public void pause(GenericContainer<?> store) {
        docker().pauseContainerCmd(store.getContainerId()).exec();
    }

    public void unpause(GenericContainer<?> store) {
        docker().unpauseContainerCmd(store.getContainerId()).exec();
    }

    /** SIGKILL, then a new, empty server at the same address. */
    public void restartRedis() {
        killRedis();
        startRedis();
    }

    /** SIGKILL, which reaches a paused process too. */
    public void killRedis() {
        docker().killContainerCmd(redis.getContainerId()).exec();
    }

    public void startRedis() {
        docker().startContainerCmd(redis.getContainerId()).exec();
    }

    public void stop() {
        postgres.stop();
        redis.stop();
    }

    private static DockerClient docker() {
        return DockerClientFactory.instance().client();
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
