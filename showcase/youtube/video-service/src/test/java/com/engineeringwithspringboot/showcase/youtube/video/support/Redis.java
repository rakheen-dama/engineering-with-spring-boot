package com.engineeringwithspringboot.showcase.youtube.video.support;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** Compose's Redis with its settings. Tests that break it use one of their own. */
public final class Redis {

    public static final String PASSWORD = "test-password";
    private static Redis shared;

    private final int port = Containers.freePort();
    private final GenericContainer<?> server;
    private RedisClient client;
    private RedisCommands<String, String> commands;

    private Redis(String memory) {
        server = new GenericContainer<>("redis:8.12.1-alpine")
                .withExposedPorts(6379).withCreateContainerCmdModifier(Containers.limits(96, port, 6379))
                .withCommand("redis-server", "--requirepass", PASSWORD, "--save", "", "--appendonly", "no",
                        "--maxmemory", memory, "--maxmemory-policy", "volatile-lru")
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
        server.start();
    }

    public static synchronized Redis shared() {
        if (shared == null) {
            shared = own();
        }
        return shared;
    }

    public static Redis own() {
        return new Redis("48mb");
    }

    public static Redis small() {
        return new Redis("4mb");
    }

    public int port() {
        return port;
    }

    /** As whoever opens redis-cli. */
    public synchronized RedisCommands<String, String> commands() {
        if (commands == null) {
            client = RedisClient.create(RedisURI.builder().withHost("127.0.0.1").withPort(port)
                    .withPassword(PASSWORD.toCharArray()).withTimeout(Duration.ofSeconds(10)).build());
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
        Containers.kill(server);
    }

    /** Empty, at the same address. */
    public void start() {
        Containers.start(server);
    }

    public synchronized void stop() {
        if (client != null) {
            client.shutdown(0, 2, TimeUnit.SECONDS);                     // or it tries to reconnect until the tests end
        }
        server.stop();
    }
}
