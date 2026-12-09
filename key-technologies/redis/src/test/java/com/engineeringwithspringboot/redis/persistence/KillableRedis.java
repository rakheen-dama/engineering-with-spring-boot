package com.engineeringwithspringboot.redis.persistence;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.redis.RedisInfo;
import com.engineeringwithspringboot.redis.TestcontainersConfiguration;
import com.github.dockerjava.api.model.ExposedPort;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.testcontainers.containers.GenericContainer;

/**
 * A Redis of its own that a test may {@code kill -9} and start again: the shared one must never die.
 * The image keeps {@code /data} (RDB and AOF files) in a volume, so it survives the restart of the container.
 */
final class KillableRedis implements AutoCloseable {

    private final GenericContainer<?> container;
    private RedisClient client;
    private StatefulRedisConnection<String, String> connection;

    KillableRedis(List<String> serverArgs) {
        var command = new ArrayList<String>();
        command.add("redis-server");
        command.addAll(serverArgs);
        container = new GenericContainer<>(TestcontainersConfiguration.REDIS)
                .withCommand(command.toArray(String[]::new))
                .withExposedPorts(6379);
    }

    KillableRedis start() {
        container.start();
        connect(container.getMappedPort(6379));
        return this;
    }

    RedisCommands<String, String> redis() {
        return connection.sync();
    }

    /**
     * SIGKILL the server process (no shutdown, so no final RDB save), start it again, and reconnect. Only the
     * process dies: what it had already written to files stays in the OS page cache. A host crash is not simulated.
     */
    void killAndRestart() {
        var docker = container.getDockerClient();
        var id = container.getContainerId();
        docker.killContainerCmd(id).exec();
        docker.waitContainerCmd(id).start().awaitStatusCode();
        disconnect();

        docker.startContainerCmd(id).exec();
        // Docker picks a new host port when a container starts again, so look it up.
        var bindings = docker.inspectContainerCmd(id).exec().getNetworkSettings().getPorts()
                .getBindings().get(ExposedPort.tcp(6379));
        connect(Integer.parseInt(bindings[0].getHostPortSpec()));
    }

    /** Waits until the server answers and has finished loading its RDB/AOF from disk. */
    private void connect(int port) {
        client = RedisClient.create("redis://%s:%d".formatted(container.getHost(), port));
        await().atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> {
            if (connection == null) connection = client.connect();
            return RedisInfo.read(connection.sync(), "persistence").number("loading") == 0;
        });
    }

    private void disconnect() {
        if (connection != null) connection.close();
        if (client != null) client.shutdown();
        connection = null;
    }

    @Override
    public void close() {
        disconnect();
        container.stop();
    }
}
