package com.engineeringwithspringboot.showcase.uber.location.support;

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
import java.util.stream.Collectors;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.yaml.snakeyaml.Yaml;

/**
 * One of compose's Redis servers: its image and its own command, so the real user with their real rights. The tests look in as a
 * user of their own, who may do everything. Tests that break one use three of their own.
 */
public final class Redis {

    public static final String PASSWORD = "test-redis-password";
    private static final String TESTS = " --user tests on '>" + PASSWORD + "' '~*' +@all";
    private static List<Redis> shared;

    private final int port = Containers.freePort();
    private final GenericContainer<?> server;
    private RedisClient client;
    private RedisCommands<String, String> commands;

    private Redis() {
        var redis = compose();
        var command = ((List<?>) redis.get("command")).stream().map(part -> part.toString().replace("$$", "$").strip()).toList();
        server = new GenericContainer<>(redis.get("image").toString())
                .withExposedPorts(6379).withCreateContainerCmdModifier(Containers.limits(96, port, 6379))
                .withEnv("LOCATION_REDIS_PASSWORD", PASSWORD)
                .withCommand(command.get(0), command.get(1), command.get(2) + TESTS)
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
    }

    /** The shards, in order. */
    public static synchronized List<Redis> shared() {
        if (shared == null) {
            shared = threeNotStarted();
            shared.parallelStream().forEach(Redis::start);
        }
        return shared;
    }

    /** They have their addresses already. */
    public static List<Redis> threeNotStarted() {
        return List.of(new Redis(), new Redis(), new Redis());
    }

    /** As {@code REDIS_NODES} says it. */
    public static String nodes(List<Redis> servers) {
        return servers.stream().map(redis -> "127.0.0.1:" + redis.port).collect(Collectors.joining(","));
    }

    public int port() {
        return port;
    }

    /** As whoever opens redis-cli with all rights. Reconnects by itself. */
    public synchronized RedisCommands<String, String> commands() {
        if (commands == null) {
            client = RedisClient.create(RedisURI.builder().withHost("127.0.0.1").withPort(port)
                    .withAuthentication("tests", PASSWORD.toCharArray()).withTimeout(Duration.ofSeconds(10)).build());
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
            return compose.get("services").get("redis-1");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
