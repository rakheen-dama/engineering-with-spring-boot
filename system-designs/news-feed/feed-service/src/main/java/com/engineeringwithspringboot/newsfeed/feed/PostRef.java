package com.engineeringwithspringboot.newsfeed.feed;

/** A post as feeds store it: which one, and whose. Its text stays in post-service, so an edit changes one place. */
public record PostRef(String postId, String authorId) {
}
