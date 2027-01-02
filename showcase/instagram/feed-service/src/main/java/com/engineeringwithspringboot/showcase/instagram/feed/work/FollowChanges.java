package com.engineeringwithspringboot.showcase.instagram.feed.work;

import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Entries;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.Readers;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Follows;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Follows.Standing;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Posts;
import com.engineeringwithspringboot.showcase.instagram.feed.support.TraceContexts;
import com.engineeringwithspringboot.showcase.instagram.feed.work.Messages.FollowChange;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Somebody followed an author, or stopped (contracts/feeds.md, "Following and unfollowing"). A message is only a hint: what counts is how the
 * two stand now. That is asked before the work and after it, so no order of messages, follows and unfollows leaves a hole or somebody's posts.
 */
@Component
class FollowChanges {

    /** They follow and unfollow faster than this writes. */
    static final class StillChanging extends RuntimeException {

        private StillChanging() {
            super("still changing", null, false, false);
        }
    }

    /** Posts put into a feed for a new follow. */
    private static final int A_FEED = 200;
    private static final int ROUNDS = 3;
    /** For a fan-out that had read the followers just before the unfollow, and wrote after the clearing out. */
    private static final Duration SECOND_LOOK = Duration.ofSeconds(120);

    private final Follows follows;
    private final Posts posts;
    private final Entries entries;
    private final Readers readers;
    private final Queues queues;
    private final TraceContexts traces;
    private final String queue;

    FollowChanges(Follows follows, Posts posts, Entries entries, Readers readers, Queues queues, TraceContexts traces, FeedProperties properties) {
        this.follows = follows;
        this.posts = posts;
        this.entries = entries;
        this.readers = readers;
        this.queues = queues;
        this.traces = traces;
        this.queue = properties.queues().follows();
    }

    /**
     * @param again this message was handled before, and not to its end. Then something may be half done, and the feed is made to fit how they
     *              stand, also if that isn't what the message says: the other message has been and gone.
     *              And the try before may have changed the feed without saying so
     */
    void handle(FollowChange change, boolean again) {
        var standing = standing(change);
        if (standing.follows() != change.followed() && !again) {
            return;                                                 // the other message sees to it
        }
        if (makeItFit(change, standing) || !change.secondLook() || again) {
            readers.changed(change.readerId());                     // after the work: whoever sees the new number finds the new entries
        }
        if (!change.followed() && !change.secondLook()) {
            queues.send(queue, Messages.write(new FollowChange(false, change.readerId(), change.authorId(), true)), SECOND_LOOK, traces.carried());
        }
    }

    /** Whether the stored feed may have changed. */
    private boolean makeItFit(FollowChange change, Standing standing) {
        boolean changed = false;
        for (int round = 1; round <= ROUNDS; round++) {
            changed |= standing.follows() ? fillUp(change.readerId(), change.authorId(), standing.popular())
                    : entries.remove(change.readerId(), change.authorId()) > 0;
            var now = standing(change);
            if (now.follows() == standing.follows()) {
                return changed;
            }
            standing = now;
        }
        throw new StillChanging();
    }

    private Standing standing(FollowChange change) {
        return follows.standing(change.readerId(), change.authorId());
    }

    private boolean fillUp(String reader, String author, boolean popular) {
        if (popular || !readers.active(readers.get(reader))) {
            return false;                                           // fetched on reading; or their feed is built when they come
        }
        var newest = posts.newestBy(author, A_FEED);
        if (newest.size() == A_FEED) {
            // There may be older ones, which the feed won't have. Said first: a page that is read in between must not be trusted.
            readers.raiseFloor(reader, newest.getLast().postId());
        }
        entries.add(reader, newest);
        return !newest.isEmpty();
    }
}
