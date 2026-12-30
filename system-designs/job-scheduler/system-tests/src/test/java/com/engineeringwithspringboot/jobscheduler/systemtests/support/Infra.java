package com.engineeringwithspringboot.jobscheduler.systemtests.support;

import java.net.URI;
import java.time.Duration;
import java.util.stream.Stream;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;

/**
 * The design's infrastructure, started once per test JVM, with compose.yaml's images and settings: DynamoDB Local
 * without {@code -sharedDb} (each access key has its own tables), and ElasticMQ as SQS.
 */
public final class Infra {

    static final GenericContainer<?> DYNAMODB = new GenericContainer<>("amazon/dynamodb-local:3.3.2")
            .withCommand("-jar", "DynamoDBLocal.jar", "-inMemory", "-disableTelemetry")
            .withExposedPorts(8000).waitingFor(Wait.forHttp("/").forStatusCode(400)
                    .withStartupTimeout(Duration.ofSeconds(30)))
            // It is up in a second, but once (system-designs/news-feed) it never answered: then take another one.
            .withStartupAttempts(3);

    static final GenericContainer<?> SQS = new GenericContainer<>("softwaremill/elasticmq-native:1.7.1")
            .withExposedPorts(9324).waitingFor(Wait.forHttp("/health")
                    .withStartupTimeout(Duration.ofSeconds(30)))
            // Once it said that it had started, and never answered.
            .withStartupAttempts(3);

    static {
        Startables.deepStart(Stream.of(DYNAMODB, SQS)).join();
    }

    private Infra() {
    }

    public static URI dynamoDb() {
        return uri(DYNAMODB, 8000);
    }

    public static URI sqs() {
        return uri(SQS, 9324);
    }

    private static URI uri(GenericContainer<?> container, int port) {
        return URI.create("http://" + container.getHost() + ":" + container.getMappedPort(port));
    }
}
