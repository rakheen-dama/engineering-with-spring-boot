package com.engineeringwithspringboot.newsfeed.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Only an author's newest posts are put into the feed (here: 3). Below the last of them the stored feed has a hole, and
 * scrolling there must not step over it.
 */
class BackfillEndTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.length", 3);
    }

    @Test
    void scrollingPastTheBackfilledPostsShowsTheOlderOnesToo() {
        activeReader("ada", "bob");
        post("bob", "b0");
        post("bob", "b1");
        IntStream.range(0, 6).forEach(i -> post("cleo", "c" + i));
        eventually("before", () -> stored("ada").size(), 2);
        api.follow("ada", "cleo");
        eventually("after", () -> top("ada", 3), List.of("c5", "c4", "c3"));

        assertThat(stored("ada")).as("stored: 3 of cleo's 6, and bob's 2").hasSize(5);
        assertThat(api.scroll("ada", 2)).containsExactly("c5", "c4", "c3", "c2", "c1", "c0", "b1", "b0");
    }
}
