package com.engineeringwithspringboot.showcase.instagram.post.support;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** One of compose's Redis servers, with its settings and its one user; and the administrator, for looking. */
public final class Redis {

    public static final String PASSWORD = "test-redis-password";
    private static List<Redis> shared;

    private final int port = Containers.freePort();
    private final GenericContainer<?> server = new GenericContainer<>("redis:8.12.1-alpine")
            .withExposedPorts(6379).withCreateContainerCmdModifier(Containers.limits(64, port, 6379))
            .withCommand("redis-server", "--save", "", "--appendonly", "no", "--maxmemory", "32mb", "--maxmemory-policy", "allkeys-lru",
                    "--user", "default", "on", ">admin", "~*", "+@all",
                    "--user", "post", "on", ">" + PASSWORD, "~post:*", "+@all", "-@admin", "-@dangerous")
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
    private RedisClient client;
    private RedisCommands<String, String> commands;

    private Redis() {
    }

    /** The three that most tests share; who breaks one takes {@link #own}. */
    public static synchronized List<Redis> shared() {
        if (shared == null) {
            shared = own();
        }
        return shared;
    }

    public static List<Redis> own() {
        var three = List.of(new Redis(), new Redis(), new Redis());
        three.forEach(redis -> redis.server.start());
        return three;
    }

    /** As {@code REDIS_NODES}. */
    public static String nodes(List<Redis> three) {
        return three.stream().map(redis -> "127.0.0.1:" + redis.port).collect(Collectors.joining(","));
    }

    public int port() {
        return port;
    }

    public synchronized RedisCommands<String, String> commands() {
        if (commands == null) {
            client = RedisClient.create(RedisURI.builder().withHost("127.0.0.1").withPort(port).withPassword("admin".toCharArray())
                    .withTimeout(Duration.ofSeconds(10)).build());
            commands = client.connect().sync();
        }
        return commands;
    }

    /** Whether the service has a connection to it. */
    public boolean isUsed() {
        return commands().clientList().contains("user=post");
    }

    public void pause() {
        Containers.pause(server);
    }

    public void goOn() {
        Containers.goOn(server);
    }

    public void kill() {
        Containers.kill(server);
    }

    /** Empty, at the same address. */
    public void start() {
        Containers.start(server);
    }

    public synchronized void stop() {
        if (client != null) {
            client.shutdown(Duration.ZERO, Duration.ofSeconds(2));
        }
        server.stop();
    }

}
