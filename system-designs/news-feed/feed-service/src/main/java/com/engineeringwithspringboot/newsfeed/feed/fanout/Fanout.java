package com.engineeringwithspringboot.newsfeed.feed.fanout;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.Celebrities;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.FanoutTo;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.Jobs;
import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Follows;
import com.engineeringwithspringboot.newsfeed.feed.store.FeedStore;
import com.engineeringwithspringboot.newsfeed.feed.store.Readers;
import java.util.List;
import org.springframework.stereotype.Component;

/** Fan-out on write: a new post goes into the feed of everybody who follows its author. */
@Component
class Fanout {

    private static final int COPIES_AT_ONCE = 100;

    /** Part of a post's followers ({@code feed-fanout-chunks} messages; only feed-service sends and reads them). */
    record Chunk(PostRef post, List<String> followerIds) {
    }

    private final Follows follows;
    private final FeedStore store;
    private final Readers readers;
    private final ChunkQueue chunks;
    private final FeedHooks hooks;
    private final FeedProperties properties;

    Fanout(Follows follows, FeedStore store, Readers readers, ChunkQueue chunks, FeedHooks hooks,
           FeedProperties properties) {
        this.follows = follows;
        this.store = store;
        this.readers = readers;
        this.chunks = chunks;
        this.hooks = hooks;
        this.properties = properties;
    }

    void newPost(PostRef post) {
        if (properties.celebrities() == Celebrities.HYBRID && follows.account(post.authorId()).celebrity()) {
            return;                                         // readers fetch it themselves (episode 7)
        }
        var page = follows.followers(post.authorId(), null, properties.chunkSize());
        if (properties.jobs() == Jobs.WHOLE || page.next() == null) {
            copyToAll(post, page);
        } else {
            split(post, page);
        }
    }

    /**
     * Episode 6's ❌ option (with a small audience, simply the job): one message stands for all the work. If the worker
     * dies, or takes longer than the message stays hidden, another one starts from the first follower.
     */
    private void copyToAll(PostRef post, Follows.Page page) {
        copy(new Chunk(post, page.userIds()));
        while (page.next() != null) {
            page = follows.followers(post.authorId(), page.next(), properties.chunkSize());
            copy(new Chunk(post, page.userIds()));
        }
    }

    /** Episode 6's fix: this message only deals out the followers, each chunk a message of its own on another queue. */
    private void split(PostRef post, Follows.Page page) {
        chunks.send(new Chunk(post, page.userIds()));
        while (page.next() != null) {
            page = follows.followers(post.authorId(), page.next(), properties.chunkSize());
            chunks.send(new Chunk(post, page.userIds()));
        }
    }

    void copy(Chunk chunk) {
        var followers = properties.fanoutTo() == FanoutTo.ACTIVE_ONLY ? readers.activeOnes(chunk.followerIds())
                : chunk.followerIds();
        for (int from = 0; from < followers.size(); from += COPIES_AT_ONCE) {
            var some = followers.subList(from, Math.min(from + COPIES_AT_ONCE, followers.size()));
            hooks.beforeCopies(chunk.post(), some.size());
            store.add(chunk.post(), some);
        }
    }
}
