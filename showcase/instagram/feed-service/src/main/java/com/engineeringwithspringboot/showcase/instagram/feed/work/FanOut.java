package com.engineeringwithspringboot.showcase.instagram.feed.work;

import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Entries;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.FanOuts;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Readers;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Follows;
import com.engineeringwithspringboot.showcase.instagram.feed.support.TraceContexts;
import com.engineeringwithspringboot.showcase.instagram.feed.work.Messages.Chunk;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

/** A new post goes into the feed of everybody who follows its author (contracts/feeds.md, "A new post"). Any of it may be done twice. */
@Component
class FanOut {

    private static final int A_CHUNK = Messages.MOST_FOLLOWERS;

    private final Follows follows;
    private final Entries entries;
    private final Readers readers;
    private final FanOuts fanOuts;
    private final Queues queues;
    private final TraceContexts traces;
    private final String chunks;

    FanOut(Follows follows, Entries entries, Readers readers, FanOuts fanOuts, Queues queues, TraceContexts traces, FeedProperties properties) {
        this.follows = follows;
        this.entries = entries;
        this.readers = readers;
        this.fanOuts = fanOuts;
        this.queues = queues;
        this.traces = traces;
        this.chunks = properties.queues().chunks();
    }

    void newPost(PostRef post) {
        var author = follows.account(post.authorId());
        if (author.isEmpty()) {
            return;
        }
        if (author.get().popular()) {
            fanOuts.toNobody(post.postId());                        // readers fetch it themselves
            return;
        }
        var page = follows.followers(post.authorId(), null, A_CHUNK);
        if (page.next() == null) {
            copy(post, 0, page.personIds());
        } else {
            dealOut(post, page);
        }
    }

    /** This message only deals out the followers. Each chunk is a message of its own, on another queue: no other post waits for them. */
    private void dealOut(PostRef post, Follows.Page page) {
        for (int part = 0; ; part++) {
            if (!page.personIds().isEmpty()) {
                queues.send(chunks, Messages.write(new Chunk(post.postId(), post.authorId(), part, page.personIds())),
                        Duration.ZERO, traces.carried());
            }
            if (page.next() == null) {
                return;
            }
            page = follows.followers(post.authorId(), page.next(), A_CHUNK);
        }
    }

    void copy(Chunk chunk) {
        copy(chunk.post(), chunk.part(), chunk.followerIds());
    }

    private void copy(PostRef post, int part, List<String> followers) {
        var active = readers.activeOnes(followers);
        entries.add(post, active);
        fanOuts.done(post.postId(), part, followers.size(), active.size());
    }
}
