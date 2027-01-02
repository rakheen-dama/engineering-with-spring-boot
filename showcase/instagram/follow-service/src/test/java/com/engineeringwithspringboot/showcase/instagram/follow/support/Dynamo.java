package com.engineeringwithspringboot.showcase.instagram.follow.support;

import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.streams.DynamoDbStreamsClient;

/** Compose's DynamoDB, one for all tests. Each access key has its own tables, so a test that wants to be alone takes a key of its own. */
public final class Dynamo {

    private static final int PORT = Containers.freePort();
    private static final GenericContainer<?> SERVER = new GenericContainer<>("amazon/dynamodb-local:3.3.2")
            .withExposedPorts(8000).withCreateContainerCmdModifier(Containers.limits(512, PORT, 8000))
            .withCommand("-Xmx192m", "-jar", "DynamoDBLocal.jar", "-inMemory", "-disableTelemetry")
            .waitingFor(Wait.forListeningPorts(8000)).withStartupTimeout(Duration.ofMinutes(2));

    static {
        SERVER.start();
    }

    private Dynamo() {
    }

    public static int port() {
        return PORT;
    }

    public static String url() {
        return "http://127.0.0.1:" + PORT;
    }

    public static DynamoDbClient client(String accessKey) {
        return DynamoDbClient.builder().endpointOverride(URI.create(url())).region(Region.EU_WEST_1).credentialsProvider(key(accessKey)).build();
    }

    public static DynamoDbStreamsClient streams(String accessKey) {
        return DynamoDbStreamsClient.builder().endpointOverride(URI.create(url())).region(Region.EU_WEST_1).credentialsProvider(key(accessKey))
                .build();
    }

    static StaticCredentialsProvider key(String accessKey) {
        return StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, "local"));
    }

    public static void create(DynamoDbClient dynamoDb, CreateTableRequest... tables) {
        for (var table : tables) {
            dynamoDb.createTable(table);
            dynamoDb.waiter().waitUntilTableExists(b -> b.tableName(table.tableName()));
        }
    }

    public static Map<String, AttributeValue> row(String... namesAndValues) {
        var row = new HashMap<String, AttributeValue>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            row.put(namesAndValues[i], AttributeValue.fromS(namesAndValues[i + 1]));
        }
        return row;
    }

    public static List<Map<String, AttributeValue>> rows(DynamoDbClient dynamoDb, String table) {
        return dynamoDb.scanPaginator(b -> b.tableName(table).consistentRead(true)).items().stream().toList();
    }

    /** It stands still, and goes on whatever the test does. */
    public static void whilePaused(Runnable test) {
        Containers.pause(SERVER);
        try {
            test.run();
        } finally {
            Containers.goOn(SERVER);
            try (var dynamoDb = client("anybody")) {
                await().atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> dynamoDb.listTables() != null);
            }
        }
    }
}
