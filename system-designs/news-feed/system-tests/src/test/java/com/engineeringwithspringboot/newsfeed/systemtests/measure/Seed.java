package com.engineeringwithspringboot.newsfeed.systemtests.measure;

import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Infra;
import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.WriteRequest;

/** Writes straight into the services' tables: a hundred thousand follows through the API would take all day. */
final class Seed implements AutoCloseable {

    private final DynamoDbClient follows;
    private final DynamoDbClient feed;

    Seed(SystemUnderTest system) {
        this.follows = client(system.accessKey(Service.FOLLOWS));
        this.feed = client(system.accessKey(Service.FEED));
    }

    void follow(List<String> followers, List<String> followees) {
        write(follows, "follows", followers.stream().flatMap(a -> followees.stream()
                .map(b -> Map.of("follower_id", fromS(a), "followee_id", fromS(b)))).toList());
        write(follows, "accounts", followees.stream().map(b -> Map.of("user_id", fromS(b),
                "followers", fromN(String.valueOf(followers.size())))).toList());
    }

    void active(List<String> readers, long nowMillis) {
        write(feed, "readers", readers.stream().map(r -> Map.of("user_id", fromS(r),
                "last_seen", fromN(String.valueOf(nowMillis)))).toList());
    }

    private static void write(DynamoDbClient dynamoDb, String table, List<Map<String, AttributeValue>> items) {
        try (var threads = Executors.newFixedThreadPool(8)) {
            var batches = IntStream.range(0, (items.size() + 24) / 25).mapToObj(i -> threads.submit(() -> {
                var batch = items.subList(i * 25, Math.min(i * 25 + 25, items.size())).stream()
                        .map(item -> WriteRequest.builder().putRequest(p -> p.item(item)).build()).toList();
                var left = dynamoDb.batchWriteItem(b -> b.requestItems(Map.of(table, batch))).unprocessedItems();
                if (!left.isEmpty()) {
                    throw new IllegalStateException("not everything was written");
                }
            })).toList();
            for (var batch : batches) {
                batch.get();
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static DynamoDbClient client(String accessKey) {
        return DynamoDbClient.builder().endpointOverride(Infra.dynamoDb()).region(Region.EU_WEST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, "local")))
                .build();
    }

    @Override
    public void close() {
        follows.close();
        feed.close();
    }
}
