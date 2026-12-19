package com.engineeringwithspringboot.newsfeed.feed.read;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.FanoutTo;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.OnOutage;
import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.UuidV7;
import com.engineeringwithspringboot.newsfeed.feed.store.FeedStore;
import com.engineeringwithspringboot.newsfeed.feed.store.Readers;
import com.engineeringwithspringboot.newsfeed.feed.store.Readers.Reader;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClientException;

/**
 * Episode 3's fix: the page was put together when the posts were made, so reading it is one query, however many
 * accounts the reader follows. Merged into it are the posts of the celebrities they follow (episode 7).
 */
class PrecomputedFeed implements FeedBuild {

    private static final Logger log = LoggerFactory.getLogger(PrecomputedFeed.class);
    private static final Duration NOTE_VISITS_EVERY = Duration.ofDays(1);

    private final FeedStore store;
    private final Readers readers;
    private final CelebrityPosts celebrities;
    private final OnReadFeed onRead;
    private final FeedProperties properties;
    private final InstantSource clock;

    PrecomputedFeed(FeedStore store, Readers readers, CelebrityPosts celebrities, OnReadFeed onRead,
                    FeedProperties properties, InstantSource clock) {
        this.store = store;
        this.readers = readers;
        this.celebrities = celebrities;
        this.onRead = onRead;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * The stored feed has every post down to its floor, except the celebrities', which are fetched. So the newest of
     * both together are right, as long as the page doesn't reach below the floor. If it does, or if it isn't full, what
     * is stored has ended and the feed may go on: somebody scrolled far, or follows few who post little.
     */
    @Override
    public Page page(String userId, String before, int size) {
        // The page first, then how far down it can be trusted: a backfill raises the floor before it stores anything.
        var stored = store.page(userId, before, size);
        var reader = readers.get(userId);
        if (hasStopped(reader)) {
            try {
                build(userId);
            } catch (RestClientException e) {
                return storedOnly(userId, before, size, e);     // not built now; the next visit tries again
            }
            stored = store.page(userId, before, size);
            reader = readers.get(userId);
        } else {
            noteVisit(userId, reader);
        }
        var fetched = celebrities.of(userId, before, size);
        var page = FeedBuild.newest(size, Stream.of(stored, fetched.posts()));
        if (fetched.partial() || page.size() == size && page.getLast().postId().compareTo(floor(reader)) >= 0) {
            return new Page(page, fetched.partial());
        }
        try {
            return onRead.page(userId, before, size);
        } catch (RestClientException e) {
            return storedOnly(userId, before, size, e);
        }
    }

    /** Episode 11: what feed-service has itself. */
    private Page storedOnly(String userId, String before, int size, RestClientException outage) {
        if (properties.onOutage() == OnOutage.FAIL) {
            throw outage;
        }
        log.warn("a feed from what is stored: {}", outage.toString());
        return new Page(store.page(userId, before, size), true);
    }

    /** Episode 9: workers skip whoever hasn't been here for a while, so their feed has stopped. */
    private boolean hasStopped(Reader reader) {
        return properties.fanoutTo() == FanoutTo.ACTIVE_ONLY && (!readers.active(reader) || reader.building());
    }

    private void noteVisit(String userId, Reader reader) {
        if (properties.fanoutTo() == FanoutTo.ACTIVE_ONLY
                && reader.lastSeen().isBefore(clock.instant().minus(NOTE_VISITS_EVERY))) {
            readers.seen(userId);
        }
    }

    /**
     * First the reader is marked as active, then the feed is built: a post made in between is copied, and one made before
     * is found by the build. The other way round, a post could fall between the two.
     */
    private void build(String userId) {
        readers.building(userId);
        var newest = onRead.page(userId, null, properties.length()).posts();
        if (newest.size() == properties.length()) {
            readers.raiseFloor(userId, newest.getLast().postId());
        }
        store.add(userId, newest);
        readers.built(userId);
    }

    /** Below this id the stored feed may have holes: never filled, or already expired. */
    private String floor(Reader reader) {
        var kept = UuidV7.firstAt(clock.instant().minus(properties.retention()));
        return reader.floor().compareTo(kept) > 0 ? reader.floor() : kept;
    }

    /** For {@link CelebrityPosts}: posts, and whether some are missing. */
    record Fetched(List<PostRef> posts, boolean partial) {
    }
}
