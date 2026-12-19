package com.engineeringwithspringboot.newsfeed.posts;

import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.newsfeed.posts.aws.Parallel;
import com.engineeringwithspringboot.newsfeed.posts.trace.TraceContexts;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;

/** The posts table: by id, and (the {@code by-author} index) an author's posts, newest first. */
@Repository
public class PostStore {

    static final String TABLE = "posts";
    static final String BY_AUTHOR = "by-author";

    private static final int MOST_PER_BATCH_GET = 100;
    private static final int WAIT_FOR_A_TURN_MS = 500;
    static final int QUERIES_AT_ONCE = 32;             // for one feed

    /** The edit was refused because the post is somebody else's. */
    static class NotTheAuthor extends RuntimeException {
    }

    /** As many feeds are being built as this instance can bear. */
    static class TooBusy extends RuntimeException {
    }

    private final DynamoDbClient dynamoDb;
    private final TraceContexts traces;
    private final InstantSource clock;
    private final Semaphore feedReads;

    @Autowired
    PostStore(DynamoDbClient dynamoDb, TraceContexts traces, InstantSource clock, PostsProperties properties) {
        this(dynamoDb, traces, clock, properties.feedReadsAtOnce());
    }

    PostStore(DynamoDbClient dynamoDb, TraceContexts traces, InstantSource clock, int feedReadsAtOnce) {
        this.dynamoDb = dynamoDb;
        this.traces = traces;
        this.clock = clock;
        this.feedReads = new Semaphore(feedReadsAtOnce);
    }

    Post create(String authorId, String content) {
        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var post = new Post(UuidV7.next(now), authorId, content, now);
        var item = new HashMap<>(Map.of("post_id", fromS(post.postId()), "author_id", fromS(authorId),
                "content", fromS(content)));
        var trace = traces.current();
        if (trace != null) {
            item.put("traceparent", fromS(trace));          // whoever takes the post from the stream continues the trace
        }
        dynamoDb.putItem(b -> b.tableName(TABLE).item(item).conditionExpression("attribute_not_exists(post_id)"));
        return post;
    }

    /** Empty if there is no such post. */
    Optional<Post> edit(String authorId, String postId, String content) {
        try {
            var item = dynamoDb.updateItem(b -> b.tableName(TABLE).key(Map.of("post_id", fromS(postId)))
                    .updateExpression("SET content = :content")
                    .conditionExpression("author_id = :author")
                    .expressionAttributeValues(Map.of(":content", fromS(content), ":author", fromS(authorId)))
                    .returnValues(ReturnValue.ALL_NEW)
                    .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)).attributes();
            return Optional.of(post(item));
        } catch (ConditionalCheckFailedException e) {
            if (e.hasItem()) {
                throw new NotTheAuthor();
            }
            return Optional.empty();
        }
    }

    /** The posts that exist among {@code ids}, in no particular order. */
    public List<Post> byIds(List<String> ids) {
        var found = new ArrayList<Post>();
        for (int from = 0; from < ids.size(); from += MOST_PER_BATCH_GET) {
            var keys = ids.subList(from, Math.min(from + MOST_PER_BATCH_GET, ids.size())).stream()
                    .map(id -> Map.of("post_id", fromS(id))).toList();
            var ask = Map.of(TABLE, KeysAndAttributes.builder().keys(keys).build());
            while (!ask.isEmpty()) {
                var request = ask;
                var answer = dynamoDb.batchGetItem(b -> b.requestItems(request));
                answer.responses().getOrDefault(TABLE, List.of()).forEach(item -> found.add(post(item)));
                ask = answer.unprocessedKeys();
            }
        }
        return found;
    }

    /** An author's posts older than the post {@code before} (null: the newest ones), newest first. One Query. */
    List<Post.Ref> byAuthor(String authorId, String before, int limit) {
        var values = new HashMap<>(Map.of(":author", fromS(authorId)));
        if (before != null) {
            values.put(":before", fromS(before));
        }
        return dynamoDb.query(b -> b.tableName(TABLE).indexName(BY_AUTHOR)
                        .keyConditionExpression("author_id = :author" + (before == null ? "" : " AND post_id < :before"))
                        .expressionAttributeValues(values).scanIndexForward(false).limit(limit))
                .items().stream().map(i -> new Post.Ref(i.get("post_id").s(), i.get("author_id").s())).toList();
    }

    /**
     * The newest posts of all these authors together: fan-out on read, a Query for each of them (episode 3). The work
     * goes on even when the caller has stopped waiting, so only a few run at once and the others are soon refused: piled
     * up, they would take the memory that everybody's posts are read with.
     */
    List<Post.Ref> byAuthors(List<String> authorIds, String before, int limit) {
        if (!freeSoon()) {
            throw new TooBusy();
        }
        try {
            return Parallel.map(authorIds, QUERIES_AT_ONCE, author -> byAuthor(author, before, limit)).stream()
                    .flatMap(List::stream).sorted(Comparator.comparing(Post.Ref::postId).reversed()).limit(limit).toList();
        } finally {
            feedReads.release();
        }
    }

    private boolean freeSoon() {
        try {
            return feedReads.tryAcquire(WAIT_FOR_A_TURN_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static Post post(Map<String, AttributeValue> item) {
        var id = item.get("post_id").s();
        return new Post(id, item.get("author_id").s(), item.get("content").s(), UuidV7.timeOf(id));
    }
}
