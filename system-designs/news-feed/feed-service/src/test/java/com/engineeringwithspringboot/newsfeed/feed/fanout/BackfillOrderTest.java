package com.engineeringwithspringboot.newsfeed.feed.fanout;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.engineeringwithspringboot.newsfeed.feed.FeedProperties;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.Celebrities;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.FanoutTo;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.OnFollow;
import com.engineeringwithspringboot.newsfeed.feed.FeedProperties.OnOutage;
import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Follows;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Posts;
import com.engineeringwithspringboot.newsfeed.feed.store.FeedStore;
import com.engineeringwithspringboot.newsfeed.feed.store.Readers;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** An author's newest posts come without the older ones, so the feed has a hole: that is said before it is made. */
class BackfillOrderTest {

    private static final FeedProperties PROPERTIES = new FeedProperties(Set.of(), null, null, null, null, Celebrities.PUSH, OnFollow.BACKFILL,
            FanoutTo.EVERYONE, OnOutage.PARTIAL, 2, 0, Duration.ofDays(30), Duration.ofDays(30), Duration.ofSeconds(1),
            Duration.ofSeconds(1), null, null);

    @Test
    void theFloorIsRaisedBeforeTheEntriesAreStored() {
        var posts = mock(Posts.class);
        var store = mock(FeedStore.class);
        var readers = mock(Readers.class);
        var recent = List.of(new PostRef("post-9", "cleo"), new PostRef("post-8", "cleo"));
        when(posts.byAuthor("cleo", null, 2)).thenReturn(recent);

        new Backfill(mock(Follows.class), posts, store, readers, new FeedHooks() { }, PROPERTIES)
                .followed(new Backfill.Followed("ada", "cleo"));

        var order = inOrder(readers, store);
        order.verify(readers).raiseFloor("ada", "post-8");
        order.verify(store).add("ada", recent);
    }
}
