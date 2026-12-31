package com.engineeringwithspringboot.showcase.topk.toptitles.support;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.yaml.snakeyaml.Yaml;

/** Compose's Redis: its image and its own command, so the real user with their real rights. One for the whole test run. */
public final class Redis {

    public static final String PASSWORD = "test-redis-password";

    private static final GenericContainer<?> SERVER = server();

    static {
        SERVER.start();
    }

    private Redis() {
    }

    public static RedisClient as(String user, String password) {
        return RedisClient.create(RedisURI.builder().withHost(SERVER.getHost()).withPort(SERVER.getMappedPort(6379))
                .withAuthentication(user, password.toCharArray()).withTimeout(Duration.ofSeconds(10)).build());
    }

    private static GenericContainer<?> server() {
        var redis = compose();
        var command = ((List<?>) redis.get("command")).stream().map(part -> part.toString().replace("$$", "$").strip()).toArray(String[]::new);
        return new GenericContainer<>(redis.get("image").toString())
                .withExposedPorts(6379).withCreateContainerCmdModifier(Containers.limits(128))
                .withEnv("TITLES_REDIS_PASSWORD", PASSWORD)
                .withCommand(command)
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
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
