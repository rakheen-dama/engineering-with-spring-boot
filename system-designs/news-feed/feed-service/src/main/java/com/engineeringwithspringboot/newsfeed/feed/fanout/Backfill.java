package com.engineeringwithspringboot.newsfeed.feed.fanout;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.Celebrities;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.FanoutTo;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.OnFollow;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Follows;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Posts;
import com.engineeringwithspringboot.newsfeed.feed.store.FeedStore;
import com.engineeringwithspringboot.newsfeed.feed.store.Readers;
import org.springframework.stereotype.Component;

/**
 * Episode 8: somebody followed an author. Fan-out only covers what comes next, so the author's recent posts are put
 * into the follower's feed. A post made meanwhile is copied by both, and is there once (episode 5).
 */
@Component
class Backfill {

    /** A {@code feed-follows} message ({@code contracts/events/followed.schema.json}). */
    record Followed(String followerId, String followeeId) {
    }

    private final Follows follows;
    private final Posts posts;
    private final FeedStore store;
    private final Readers readers;
    private final FeedHooks hooks;
    private final FeedProperties properties;

    Backfill(Follows follows, Posts posts, FeedStore store, Readers readers, FeedHooks hooks, FeedProperties properties) {
        this.follows = follows;
        this.posts = posts;
        this.store = store;
        this.readers = readers;
        this.hooks = hooks;
        this.properties = properties;
    }

    void followed(Followed follow) {
        if (properties.onFollow() == OnFollow.NOTHING) {
            return;
        }
        if (properties.fanoutTo() == FanoutTo.ACTIVE_ONLY && !readers.active(readers.get(follow.followerId()))) {
            return;                                         // their feed is built when they come (episode 9)
        }
        if (properties.celebrities() == Celebrities.HYBRID && follows.account(follow.followeeId()).celebrity()) {
            return;                                         // fetched on read (episode 7)
        }
        var recent = posts.byAuthor(follow.followeeId(), null, properties.length());
        hooks.beforeBackfill(follow.followerId(), follow.followeeId());
        if (recent.size() == properties.length()) {
            // There may be older ones, which the feed won't have. Said first: a page read in between must not be trusted.
            readers.raiseFloor(follow.followerId(), recent.getLast().postId());
        }
        store.add(follow.followerId(), recent);
    }
}
