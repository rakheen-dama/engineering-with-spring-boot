package com.engineeringwithspringboot.showcase.instagram.post.posts;

import static com.engineeringwithspringboot.showcase.instagram.post.stores.Schema.BY_AUTHOR;
import static com.engineeringwithspringboot.showcase.instagram.post.stores.Schema.POSTS;

import com.engineeringwithspringboot.showcase.instagram.post.support.Traces;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;
import software.amazon.awssdk.services.dynamodb.model.Select;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The table {@code posts} (contracts/dynamodb.md). */
@Component
public class PostTable {

    static final int MOST_COUNTED = 1_000;
    private static final int TRIES = 5;

    private final DynamoDbClient dynamoDb;
    private final Traces traces;
    private final JsonMapper json;

    PostTable(DynamoDbClient dynamoDb, Traces traces, JsonMapper json) {
        this.dynamoDb = dynamoDb;
        this.traces = traces;
        this.json = json.rebuild().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();      // a later version's rows
    }

    /** A new post. Who takes it from the stream goes on with the trace of this request. */
    public Map<String, AttributeValue> row(String id, String author, String caption, Kind kind, Media media, String draftId) {
        var row = new HashMap<>(Map.of("post_id", text(id), "author_id", text(author), "caption", text(caption), "kind", text(kind.key()),
                "media", text(json.writeValueAsString(media)), "draft_id", text(draftId)));
        var trace = traces.current();
        if (trace != null) {
            row.put("traceparent", text(trace));
        }
        return row;
    }

    /** Those that exist, in no particular order. At most 100, each once. */
    List<Post> byIds(Collection<String> ids) {
        var found = new ArrayList<Post>();
        if (ids.isEmpty()) {
            return found;
        }
        var ask = Map.of(POSTS, KeysAndAttributes.builder().keys(ids.stream().map(id -> Map.of("post_id", text(id))).toList()).build());
        for (int i = 1; ; i++) {
            var request = ask;
            var answer = dynamoDb.batchGetItem(b -> b.requestItems(request));
            answer.responses().getOrDefault(POSTS, List.of()).forEach(row -> found.add(post(row)));
            ask = answer.unprocessedKeys();
            if (ask.isEmpty()) {
                return found;
            }
            if (i == TRIES) {
                throw SdkClientException.create("DynamoDB left keys unprocessed " + TRIES + " times");       // as if it didn't answer
            }
            pause(20L << i);
        }
    }

    /** An author's posts older than {@code before} (null: all), newest first. */
    List<Post.Ref> byAuthor(String author, String before, int limit) {
        var values = new HashMap<>(Map.of(":author", text(author)));
        if (before != null) {
            values.put(":before", text(before));
        }
        return dynamoDb.query(b -> b.tableName(POSTS).indexName(BY_AUTHOR)
                        .keyConditionExpression("author_id = :author" + (before == null ? "" : " AND post_id < :before"))
                        .expressionAttributeValues(values).scanIndexForward(false).limit(limit))
                .items().stream().map(row -> new Post.Ref(row.get("post_id").s(), row.get("author_id").s())).toList();
    }

    /** How many posts they have; {@value #MOST_COUNTED} means that many or more. */
    int count(String author) {
        return dynamoDb.query(b -> b.tableName(POSTS).indexName(BY_AUTHOR).keyConditionExpression("author_id = :author")
                .expressionAttributeValues(Map.of(":author", text(author))).select(Select.COUNT).limit(MOST_COUNTED)).count();
    }

    private Post post(Map<String, AttributeValue> row) {
        return new Post(row.get("post_id").s(), row.get("author_id").s(), row.get("caption").s(), Kind.of(row.get("kind").s()),
                json.readValue(row.get("media").s(), Media.class), row.get("draft_id").s());
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static AttributeValue text(String text) {
        return AttributeValue.fromS(text);
    }
}
