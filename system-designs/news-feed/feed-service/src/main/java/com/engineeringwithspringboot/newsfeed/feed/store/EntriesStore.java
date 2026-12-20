package com.engineeringwithspringboot.newsfeed.feed.store;

import static com.engineeringwithspringboot.newsfeed.feed.Schema.ENTRIES;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.UuidV7;
import com.engineeringwithspringboot.newsfeed.feed.aws.Parallel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.WriteRequest;

/**
 * Episode 5's fix: an item per reader and post, sorted by post id. Writing the same entry again replaces it with
 * itself, whatever order the messages come in the sort key puts them right, and an entry costs one write unit however
 * long the feed is. A request writes 25 of them.
 */
class EntriesStore implements FeedStore {

    private static final int MOST_PER_BATCH_WRITE = 25;
    private static final int BATCHES_AT_ONCE = 4;

    private final DynamoDbClient dynamoDb;
    private final Duration retention;

    EntriesStore(DynamoDbClient dynamoDb, Duration retention) {
        this.dynamoDb = dynamoDb;
        this.retention = retention;
    }

    @Override
    public void add(PostRef post, List<String> userIds) {
        write(userIds.stream().map(user -> entry(user, post)).toList());
    }

    @Override
    public void add(String userId, List<PostRef> posts) {
        write(posts.stream().map(post -> entry(userId, post)).toList());
    }

    @Override
    public List<PostRef> page(String userId, String before, int limit) {
        var values = new HashMap<>(Map.of(":user", fromS(userId)));
        if (before != null) {
            values.put(":before", fromS(before));
        }
        return dynamoDb.query(b -> b.tableName(ENTRIES)
                        .keyConditionExpression("user_id = :user" + (before == null ? "" : " AND post_id < :before"))
                        .expressionAttributeValues(values).scanIndexForward(false).limit(limit))
                .items().stream().map(i -> new PostRef(i.get("post_id").s(), i.get("author_id").s())).toList();
    }

    /** {@code expires_at} is for DynamoDB's TTL, which deletes old entries without charging for it. */
    private WriteRequest entry(String userId, PostRef post) {
        var expires = UuidV7.timeOf(post.postId()).plus(retention).getEpochSecond();
        return WriteRequest.builder().putRequest(p -> p.item(Map.of(
                "user_id", fromS(userId), "post_id", fromS(post.postId()), "author_id", fromS(post.authorId()),
                "expires_at", fromN(String.valueOf(expires))))).build();
    }

    private void write(List<WriteRequest> entries) {
        var batches = new ArrayList<List<WriteRequest>>();
        for (int from = 0; from < entries.size(); from += MOST_PER_BATCH_WRITE) {
            batches.add(entries.subList(from, Math.min(from + MOST_PER_BATCH_WRITE, entries.size())));
        }
        Parallel.map(batches, BATCHES_AT_ONCE, batch -> {
            writeAll(batch);
            return true;
        });
    }

    /** DynamoDB may take only some of a batch (throttling) and return the rest: those are sent again. */
    private void writeAll(List<WriteRequest> batch) {
        var left = Map.of(ENTRIES, batch);
        for (int attempt = 0; !left.isEmpty(); attempt++) {
            if (attempt > 0) {
                pause(attempt);
            }
            if (attempt == 10) {
                throw new IllegalStateException(left.get(ENTRIES).size() + " feed entries were not accepted");
            }
            var request = left;
            left = dynamoDb.batchWriteItem(b -> b.requestItems(request)).unprocessedItems();
        }
    }

    private static void pause(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(1, 20L << Math.min(attempt, 6)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
