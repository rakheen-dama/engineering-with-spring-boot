package com.engineeringwithspringboot.newsfeed.feed.store;

import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import java.util.List;

/** Episode 5: how the precomputed feeds are stored. */
public interface FeedStore {

    /** Puts the post into each of these feeds. A message may come twice, so this may be called twice. */
    void add(PostRef post, List<String> userIds);

    /** Puts many posts into one feed. */
    void add(String userId, List<PostRef> posts);

    /** Up to {@code limit} posts of the feed, newest first, older than {@code before} (null: from the top). */
    List<PostRef> page(String userId, String before, int limit);
}
