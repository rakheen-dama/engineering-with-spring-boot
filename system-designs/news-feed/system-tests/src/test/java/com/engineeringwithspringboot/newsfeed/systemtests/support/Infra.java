package com.engineeringwithspringboot.newsfeed.systemtests.support;


import io.lettuce.core.RedisClient;
import io.lettuce.core.api.sync.RedisCommands;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;

/**
 * The design's infrastructure, started once per test JVM, with compose.yaml's images and settings: DynamoDB Local
 * without {@code -sharedDb} (each access key has its own tables), ElasticMQ as SQS, and three Redis nodes that know
 * nothing of each other.
 */
public final class Infra {

    static final GenericContainer<?> DYNAMODB = new GenericContainer<>("amazon/dynamodb-local:3.3.2")
            .withCommand("-jar", "DynamoDBLocal.jar", "-inMemory", "-disableTelemetry")
            .withExposedPorts(8000).waitingFor(Wait.forHttp("/").forStatusCode(400)
                    .withStartupTimeout(Duration.ofSeconds(30)))
            // It is up in a second, but once, for no reason we could find, it never answered: then take another one.
            .withStartupAttempts(3);

    static final GenericContainer<?> SQS = new GenericContainer<>("softwaremill/elasticmq-native:1.7.1")
            .withExposedPorts(9324).waitingFor(Wait.forLogMessage(".*ElasticMQ server .* started.*", 1));

    static final List<GenericContainer<?>> REDIS = IntStream.range(0, 3).<GenericContainer<?>>mapToObj(i ->
            new GenericContainer<>("redis:8.12.1-alpine").withExposedPorts(6379)
                    .withCommand("redis-server", "--save", "", "--appendonly", "no")
                    .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1))).toList();

    private static final ConcurrentHashMap<Integer, RedisCommands<String, String>> CONNECTIONS = new ConcurrentHashMap<>();

    static {
        Startables.deepStart(Stream.concat(Stream.of(DYNAMODB, SQS), REDIS.stream())).join();
    }

    private Infra() {
    }

    public static URI dynamoDb() {
        return uri("http", DYNAMODB, 8000);
    }

    public static URI sqs() {
        return uri("http", SQS, 9324);
    }

    public static List<URI> redis() {
        return REDIS.stream().map(node -> uri("redis", node, 6379)).toList();
    }

    /** The tests' own connection to a cache node. */
    public static RedisCommands<String, String> redis(int node) {
        return CONNECTIONS.computeIfAbsent(node, n -> RedisClient.create(redis().get(n).toString()).connect().sync());
    }

    private static URI uri(String scheme, GenericContainer<?> container, int port) {
        return URI.create(scheme + "://" + container.getHost() + ":" + container.getMappedPort(port));
    }
}
