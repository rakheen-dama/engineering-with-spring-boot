package com.engineeringwithspringboot.newsfeed.posts;

import java.time.Instant;

public record Post(String postId, String authorId, String content, Instant createdAt) {

    /** What a feed is made of: the text comes last, when the page is put together. */
    public record Ref(String postId, String authorId) {
    }
}
