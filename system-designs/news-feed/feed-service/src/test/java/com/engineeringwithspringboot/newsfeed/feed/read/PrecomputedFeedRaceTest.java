package com.engineeringwithspringboot.newsfeed.feed.read;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.Celebrities;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.FanoutTo;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.OnFollow;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.OnOutage;
import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.UuidV7;
import com.engineeringwithspringboot.newsfeed.feed.read.PrecomputedFeed.Fetched;
import com.engineeringwithspringboot.newsfeed.feed.store.FeedStore;
import com.engineeringwithspringboot.newsfeed.feed.store.Readers;
import com.engineeringwithspringboot.newsfeed.feed.store.Readers.Reader;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * A backfill puts an author's newest posts into the feed while a page of it is read. The page has the last of them, and
 * below it a post that is older than some the feed doesn't have: shown as it is, the next page would start behind those.
 */
class PrecomputedFeedRaceTest {

    private static final Instant NOW = Instant.parse("2026-12-19T09:00:00Z");
    private static final FeedProperties PROPERTIES = new FeedProperties(Set.of(), null, null, null, null, Celebrities.PUSH, OnFollow.BACKFILL,
            FanoutTo.EVERYONE, OnOutage.PARTIAL, 2, 0, Duration.ofDays(30), Duration.ofDays(30), Duration.ofSeconds(1),
            Duration.ofSeconds(1), null, null);

    @Test
    void aPageReachingBelowAFloorRaisedMeanwhileIsNotTrusted() {
        var lastBackfilled = new PostRef(madeSecondsAgo(10), "cleo");
        var notStored = new PostRef(madeSecondsAgo(20), "cleo");
        var older = new PostRef(madeSecondsAgo(30), "bob");
        var reader = new AtomicReference<>(new Reader(NOW, "", false));

        var readers = mock(Readers.class);
        when(readers.get(anyString())).thenAnswer(call -> reader.get());
        var store = mock(FeedStore.class);
        when(store.page("ada", null, 2)).thenAnswer(call -> {
            reader.set(new Reader(NOW, lastBackfilled.postId(), false));      // the backfill, just before this read
            return List.of(lastBackfilled, older);
        });
        var celebrities = mock(CelebrityPosts.class);
        when(celebrities.of("ada", null, 2)).thenReturn(new Fetched(List.of(), false));
        var onRead = mock(OnReadFeed.class);
        when(onRead.page("ada", null, 2)).thenReturn(new FeedBuild.Page(List.of(lastBackfilled, notStored), false));

        var page = new PrecomputedFeed(store, readers, celebrities, onRead, PROPERTIES, InstantSource.fixed(NOW))
                .page("ada", null, 2);
        assertThat(page.posts()).containsExactly(lastBackfilled, notStored);
    }

    private static String madeSecondsAgo(int seconds) {
        return UuidV7.firstAt(NOW.minusSeconds(seconds));
    }
}
