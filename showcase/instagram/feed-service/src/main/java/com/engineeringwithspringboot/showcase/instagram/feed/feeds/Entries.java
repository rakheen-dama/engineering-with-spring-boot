package com.engineeringwithspringboot.showcase.instagram.feed.feeds;

import static com.engineeringwithspringboot.showcase.instagram.feed.Schema.ENTRIES;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.UuidV7;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Parallel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.WriteRequest;

/**
 * The table {@code feed-entries}: which posts are in whose feed. Writing an entry again replaces it with itself, and the key puts it in its
 * place whatever order the messages come in.
 */
@Repository
public class Entries {

    /** From when the post was made. */
    public static final Duration KEPT = Duration.ofDays(30);

    private static final int A_BATCH = 25;
    private static final int BATCHES_AT_ONCE = 4;
    private static final int TRIES = 8;

    private final DynamoDbClient dynamoDb;

    Entries(DynamoDbClient dynamoDb) {
        this.dynamoDb = dynamoDb;
    }

    /** One post, for many readers. */
    public void add(PostRef post, List<String> readers) {
        write(readers.stream().map(reader -> entry(reader, post)).toList());
    }

    /** Many posts, for one reader. */
    public void add(String reader, List<PostRef> posts) {
        write(posts.stream().map(post -> entry(reader, post)).toList());
    }

    /** Older than {@code before} (null: the newest), newest first, read consistently. */
    public List<PostRef> page(String reader, String before, int limit) {
        var values = new HashMap<>(Map.of(":reader", fromS(reader)));
        if (before != null) {
            values.put(":before", fromS(before));
        }
        return dynamoDb.query(b -> b.tableName(ENTRIES).consistentRead(true)
                        .keyConditionExpression("user_id = :reader" + (before == null ? "" : " AND post_id < :before"))
                        .expressionAttributeValues(values).scanIndexForward(false).limit(limit))
                .items().stream().map(i -> new PostRef(i.get("post_id").s(), i.get("author_id").s())).toList();
    }

    /** Takes everything of this author's out of the reader's feed; how many there were. */
    public int remove(String reader, String author) {
        var theirs = dynamoDb.queryPaginator(b -> b.tableName(ENTRIES).consistentRead(true).keyConditionExpression("user_id = :reader")
                        .filterExpression("author_id = :author").projectionExpression("user_id, post_id")
                        .expressionAttributeValues(Map.of(":reader", fromS(reader), ":author", fromS(author))))
                .items().stream().map(key -> WriteRequest.builder().deleteRequest(d -> d.key(key)).build()).toList();
        write(theirs);
        return theirs.size();
    }

    /** {@code expires_at} is for DynamoDB's TTL, which only tidies up. */
    private static WriteRequest entry(String reader, PostRef post) {
        Map<String, AttributeValue> item = Map.of("user_id", fromS(reader), "post_id", fromS(post.postId()), "author_id", fromS(post.authorId()),
                "expires_at", fromN(Long.toString(UuidV7.timeOf(post.postId()).plus(KEPT).getEpochSecond())));
        return WriteRequest.builder().putRequest(p -> p.item(item)).build();
    }

    private void write(List<WriteRequest> writes) {
        var batches = new ArrayList<List<WriteRequest>>();
        for (int from = 0; from < writes.size(); from += A_BATCH) {
            batches.add(writes.subList(from, Math.min(from + A_BATCH, writes.size())));
        }
        Parallel.map(batches, BATCHES_AT_ONCE, batch -> {
            writeAll(batch);
            return true;
        });
    }

    /** DynamoDB may take only some of a batch (throttling) and hand back the rest: those are sent again. */
    private void writeAll(List<WriteRequest> batch) {
        var left = Map.of(ENTRIES, batch);
        for (int attempt = 0; !left.isEmpty(); attempt++) {
            if (attempt == TRIES) {
                throw SdkClientException.create(left.get(ENTRIES).size() + " feed entries were not accepted");
            }
            if (attempt > 0) {
                pause(attempt);
            }
            var request = left;
            left = dynamoDb.batchWriteItem(b -> b.requestItems(request)).unprocessedItems();
        }
    }

    /** Before the next try of what DynamoDB didn't take. */
    static void pause(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(1, 20L << attempt));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }
}
