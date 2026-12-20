package com.engineeringwithspringboot.newsfeed.feed.fanout;

import com.engineeringwithspringboot.newsfeed.feed.PostRef;

/** Test seams in the workers: the system tests hold them here, or "crash" them by throwing. */
public interface FeedHooks {

    /** About to copy the post to this many feeds. */
    default void beforeCopies(PostRef post, int feeds) {
    }

    /** A new follower's feed is about to get the author's posts, which were read just now. */
    default void beforeBackfill(String followerId, String authorId) {
    }
}
