package com.engineeringwithspringboot.showcase.instagram.post.posts;

import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import java.time.Instant;

/** A row of the table {@code posts}. Posts never change. */
record Post(String id, String authorId, String caption, Kind kind, Media media, String draftId) {

    /** Which post, and whose: what feeds are made of. */
    record Ref(String postId, String authorId) {
    }

    Instant createdAt() {
        return Ids.timeOf(id);
    }
}
