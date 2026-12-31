package com.engineeringwithspringboot.showcase.topk.toptitles.support;

import static org.awaitility.Awaitility.await;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.yaml.snakeyaml.Yaml;

/**
 * Compose's Redis: its image and its own command, so the real user with their real rights. The tests look in as a user of their
 * own, who may do everything. The keys have fixed names, so whoever fills it has one of their own.
 */
public final class Redis {

    public static final String PASSWORD = "test-redis-password";
    private static final String TESTS = " --user tests on '>" + PASSWORD + "' '~*' +@all";
    private static Redis shared;

    private final int port = Containers.freePort();
    private final GenericContainer<?> server;
    private RedisClient client;
    private RedisCommands<String, String> commands;

    private Redis() {
        var redis = compose();
        var command = ((List<?>) redis.get("command")).stream().map(part -> part.toString().replace("$$", "$").strip()).toList();
        server = new GenericContainer<>(redis.get("image").toString())
                .withExposedPorts(6379).withCreateContainerCmdModifier(Containers.limits(128, port, 6379))
                .withEnv("TITLES_REDIS_PASSWORD", PASSWORD)
                .withCommand(command.get(0), command.get(1), command.get(2) + TESTS)
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
    }

    /** For those who write only what is their own. */
    public static synchronized Redis shared() {
        if (shared == null) {
            shared = started();
        }
        return shared;
    }

    public static Redis started() {
        var redis = notStarted();
        redis.start();
        return redis;
    }

    /** It has its address already. */
    public static Redis notStarted() {
        return new Redis();
    }

    public RedisClient as(String user, String password) {
        return RedisClient.create(RedisURI.builder().withHost("127.0.0.1").withPort(port).withAuthentication(user, password.toCharArray())
                .withTimeout(Duration.ofSeconds(10)).build());
    }

    public int port() {
        return port;
    }

    /** As whoever opens redis-cli with all rights. Reconnects by itself. */
    public synchronized RedisCommands<String, String> commands() {
        if (commands == null) {
            client = as("tests", PASSWORD);
            commands = client.connect().sync();
        }
        return commands;
    }

    public void pause() {
        Containers.pause(server);
    }

    public void goOn() {
        Containers.goOn(server);
    }

    public void kill() {
        disconnect();
        Containers.kill(server);
    }

    /** Empty, at the same address. */
    public void start() {
        if (server.getContainerId() == null) {
            server.start();
        } else {
            Containers.start(server);
        }
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(50)).ignoreExceptions()
                .until(() -> commands().ping().equals("PONG"));
    }

    public void stop() {
        disconnect();
        server.stop();
    }

    private synchronized void disconnect() {
        if (client != null) {
            client.shutdown(0, 2, TimeUnit.SECONDS);
            client = null;
            commands = null;
        }
    }

    private static Map<String, Object> compose() {
        try {
            Map<String, Map<String, Map<String, Object>>> compose = new Yaml().load(Files.readString(Path.of("../compose.yaml")));
            return compose.get("services").get("redis");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
