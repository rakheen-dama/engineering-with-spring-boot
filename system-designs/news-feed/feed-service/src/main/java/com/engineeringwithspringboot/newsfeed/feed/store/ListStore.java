package com.engineeringwithspringboot.newsfeed.feed.store;

import static com.engineeringwithspringboot.newsfeed.feed.Schema.LISTS;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromL;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.aws.Parallel;
import java.util.List;
import java.util.Map;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;

/**
 * Episode 5's ❌ option, the one the source describes: an item per reader with a list of posts, the new one put in
 * front. DynamoDB charges an update for the whole item, so each post costs more the longer the list is; a message that
 * comes twice puts the post in twice; and updates can't be batched, so each follower is a request.
 */
class ListStore implements FeedStore {

    private static final int UPDATES_AT_ONCE = 16;

    private final DynamoDbClient dynamoDb;
    private final int length;

    ListStore(DynamoDbClient dynamoDb, int length) {
        this.dynamoDb = dynamoDb;
        this.length = length;
    }

    @Override
    public void add(PostRef post, List<String> userIds) {
        Parallel.map(userIds, UPDATES_AT_ONCE, user -> {
            prepend(user, List.of(post));
            return true;
        });
    }

    @Override
    public void add(String userId, List<PostRef> posts) {
        prepend(userId, posts);
    }

    @Override
    public List<PostRef> page(String userId, String before, int limit) {
        var item = dynamoDb.getItem(b -> b.tableName(LISTS).key(key(userId))).item();
        return item.isEmpty() ? List.of() : item.get("posts").l().stream().map(ListStore::ref)
                .filter(p -> before == null || p.postId().compareTo(before) < 0).limit(limit).toList();
    }

    private void prepend(String userId, List<PostRef> posts) {
        if (posts.isEmpty()) {
            return;
        }
        var now = dynamoDb.updateItem(b -> b.tableName(LISTS).key(key(userId))
                .updateExpression("SET posts = list_append(:new, if_not_exists(posts, :none))")
                .expressionAttributeValues(Map.of(":none", fromL(List.of()), ":new",
                        fromL(posts.stream().map(p -> fromS(p.postId() + " " + p.authorId())).toList())))
                .returnValues(ReturnValue.UPDATED_NEW)).attributes().get("posts").l().size();
        if (now > length) {                                 // can't be part of the same update: it changes the same list
            var surplus = new StringBuilder("REMOVE posts[").append(length).append(']');
            for (int i = length + 1; i < now; i++) {
                surplus.append(", posts[").append(i).append(']');
            }
            dynamoDb.updateItem(b -> b.tableName(LISTS).key(key(userId)).updateExpression(surplus.toString()));
        }
    }

    private static PostRef ref(AttributeValue entry) {
        var parts = entry.s().split(" ");
        return new PostRef(parts[0], parts[1]);
    }

    private static Map<String, AttributeValue> key(String userId) {
        return Map.of("user_id", fromS(userId));
    }
}
