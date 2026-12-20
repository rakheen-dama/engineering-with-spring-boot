package com.engineeringwithspringboot.newsfeed.feed.read;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.Cursor;
import com.engineeringwithspringboot.newsfeed.feed.UuidV7;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Episode 2: where the next page starts. {@code post-id}: after the last post shown. {@code timestamp} ❌: before the last
 * post's time, so the other posts of that millisecond are never shown.
 */
@Component
class Cursors {

    private final Cursor cursor;

    Cursors(FeedProperties properties) {
        this.cursor = properties.cursor();
    }

    String after(String lastPostId) {
        return switch (cursor) {
            case POST_ID -> lastPostId;
            case TIMESTAMP -> String.valueOf(UuidV7.timeOf(lastPostId).toEpochMilli());
        };
    }

    /** The post id that every post of the page is older than; null for the first page. */
    String before(String given) {
        if (given == null) {
            return null;
        }
        try {
            return switch (cursor) {
                case POST_ID -> UUID.fromString(given).toString();
                case TIMESTAMP -> UuidV7.firstAt(Instant.ofEpochMilli(Long.parseLong(given)));
            };
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new IllegalArgumentException("cursor: pass the nextCursor of the last page");
        }
    }
}
