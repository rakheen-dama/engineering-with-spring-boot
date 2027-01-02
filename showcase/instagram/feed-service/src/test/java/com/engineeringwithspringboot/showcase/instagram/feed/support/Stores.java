package com.engineeringwithspringboot.showcase.instagram.feed.support;

import java.time.Duration;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.MountableFile;

/** DynamoDB Local, and ElasticMQ with compose's own config, for all tests that don't break them for good. Each test uses people and posts of its own. */
public final class Stores {

    public static final GenericContainer<?> DYNAMODB = new GenericContainer<>("amazon/dynamodb-local:3.3.2")
            .withExposedPorts(8000).withCreateContainerCmdModifier(Containers.limits(512))
            .withCommand("-Xmx192m", "-jar", "DynamoDBLocal.jar", "-inMemory", "-disableTelemetry")
            .waitingFor(Wait.forListeningPorts(8000)).withStartupTimeout(Duration.ofMinutes(2));
    public static final GenericContainer<?> SQS = new GenericContainer<>("softwaremill/elasticmq-native:1.7.1")
            .withExposedPorts(9324).withCreateContainerCmdModifier(Containers.limits(128)).withTmpFs(Map.of("/data", "rw"))
            .withCopyFileToContainer(MountableFile.forHostPath("../sqs/elasticmq.conf"), "/opt/elasticmq.conf")
            .waitingFor(Wait.forListeningPorts(9324)).withStartupTimeout(Duration.ofMinutes(2));

    static {
        Startables.deepStart(DYNAMODB, SQS).join();
    }

    private Stores() {
    }

    public static String dynamoDb() {
        return "http://127.0.0.1:" + DYNAMODB.getMappedPort(8000);
    }

    public static String sqs() {
        return "http://127.0.0.1:" + SQS.getMappedPort(9324);
    }
}
