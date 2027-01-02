package com.engineeringwithspringboot.showcase.instagram.feed.work;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.web.UserId;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The bodies of the queues' messages, read as contracts/schemas have them. Fields they don't have are ignored: more may come. */
final class Messages {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String POST_ID = "[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
    static final int MOST_FOLLOWERS = 500;

    /** Copy this post to these followers. */
    record Chunk(String postId, String authorId, int part, List<String> followerIds) {

        PostRef post() {
            return new PostRef(postId, authorId);
        }
    }

    /**
     * Something happened between two people.
     *
     * @param followed   else unfollowed
     * @param secondLook the message a worker sends itself two minutes after an unfollow
     */
    record FollowChange(boolean followed, String readerId, String authorId, boolean secondLook) {
    }

    private record FollowChanged(String type, String followerId, String authorId,
                                 @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean secondLook) {
    }

    private Messages() {
    }

    static PostRef newPost(String body) throws Unreadable {
        var message = json(body);
        return new PostRef(text(message, "postId", POST_ID), text(message, "authorId", UserId.FORM));
    }

    static Chunk chunk(String body) throws Unreadable {
        var message = json(body);
        var part = message.path("part");
        var followers = message.path("followerIds");
        check(part.isInt() && part.asInt() >= 0);
        check(followers.isArray() && !followers.isEmpty() && followers.size() <= MOST_FOLLOWERS);
        for (var follower : followers) {
            check(follower.isString() && follower.asString().matches(UserId.FORM));
        }
        return new Chunk(text(message, "postId", POST_ID), text(message, "authorId", UserId.FORM), part.asInt(),
                followers.valueStream().map(JsonNode::asString).distinct().toList());
    }

    static FollowChange followChange(String body) throws Unreadable {
        var message = json(body);
        boolean followed = text(message, "type", "followed|unfollowed").equals("followed");
        var secondLook = message.path("secondLook");
        check(secondLook.isMissingNode() || secondLook.isBoolean());
        boolean second = secondLook.asBoolean(false);
        check(!(second && followed));
        return new FollowChange(followed, text(message, "followerId", UserId.FORM), text(message, "authorId", UserId.FORM), second);
    }

    static String write(Chunk chunk) {
        return JSON.writeValueAsString(chunk);
    }

    static String write(FollowChange change) {
        return JSON.writeValueAsString(new FollowChanged(change.followed() ? "followed" : "unfollowed", change.readerId(), change.authorId(),
                change.secondLook()));
    }

    private static JsonNode json(String body) throws Unreadable {
        try {
            var message = JSON.readTree(body);
            if (!message.isMissingNode()) {
                return message;
            }
        } catch (JacksonException e) {
            // said below
        }
        throw new Unreadable("not-json");
    }

    private static String text(JsonNode message, String field, String form) throws Unreadable {
        var value = message.path(field);
        check(value.isString() && value.asString().matches(form));
        return value.asString();
    }

    private static void check(boolean fits) throws Unreadable {
        if (!fits) {
            throw new Unreadable("not-the-schema");
        }
    }
}
