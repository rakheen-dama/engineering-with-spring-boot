package com.engineeringwithspringboot.newsfeed.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.store.FeedStore;
import com.engineeringwithspringboot.newsfeed.systemtests.support.Queue;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Episode 5: what it means to put a post into a feed: cheap however long the feed is, and harmless to do twice. */
abstract class FeedEntryContract extends SystemTest {

    /** feed.layout */
    abstract String layout();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.layout", layout());
    }

    @Test
    void aPostCostsOneWriteUnitPerFollowerHoweverLongTheFeedIs() {
        activeReader("ada", "bob");
        IntStream.range(0, 200).forEach(i -> post("bob", "b" + i));
        eventually("a full feed", () -> stored("ada").size(), 200);
        awaitWorkers();

        double before = system.feedWriteUnits();
        var id = post("bob", "one more");
        eventually("copied", () -> stored("ada").getFirst(), id);
        double units = system.feedWriteUnits() - before;
        System.out.printf("episode 5, %s: %.1f write units to add a post to a feed of 200%n", layout(), units);
        assertThat(units).as("write units").isLessThanOrEqualTo(1);
    }

    @Test
    void aMessageThatComesTwiceAddsNothing() {
        activeReader("eve", "finn");
        var id = post("finn", "once");
        eventually("copied", () -> stored("eve"), List.of(id));

        Queue.send(system.queue("feed-fanout"), "{\"postId\":\"" + id + "\",\"authorId\":\"finn\"}");
        awaitWorkers();
        assertThat(stored("eve")).as("stored after the second delivery").containsExactly(id);
    }

    /** A queue doesn't keep the order: here an older post's message comes last. */
    @Test
    void aPostThatComesLateIsPutInItsPlace() {
        var older = new PostRef(post("gus", "older"), "gus");
        var newer = new PostRef(post("gus", "newer"), "gus");
        var store = system.bean(Service.FEED, FeedStore.class);
        store.add(newer, List.of("hal"));
        store.add(older, List.of("hal"));
        assertThat(stored("hal")).containsExactly(newer.postId(), older.postId());
    }
}
