package com.engineeringwithspringboot.newsfeed.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Episode 2: scrolling shows every post once, whenever it was made. */
abstract class PagingContract extends SystemTest {

    /** feed.cursor */
    abstract String cursor();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.cursor", cursor());
    }

    /** An import, or simply a busy moment: 25 posts in one millisecond, and pages of 10. */
    @Test
    void postsOfOneMillisecondAreAllShown() {
        activeReader("ada", "bob");
        IntStream.range(0, 25).forEach(i -> api.post("bob", "b" + i));         // the clock stands still
        eventually("stored", () -> stored("ada").size(), 25);

        var shown = api.scroll("ada", 10);
        System.out.printf("episode 2, %s: %d of 25 posts shown, %d different%n", cursor(), shown.size(),
                shown.stream().distinct().count());
        assertThat(shown).as("shown page by page").hasSize(25).doesNotHaveDuplicates();
    }

    @Test
    void aPostMadeWhileScrollingMovesNothing() {
        activeReader("eve", "finn");
        IntStream.range(0, 6).forEach(i -> post("finn", "f" + i));
        eventually("stored", () -> stored("eve").size(), 6);

        var first = api.feed("eve", 3, null);
        post("finn", "new");
        eventually("stored", () -> stored("eve").size(), 7);
        var second = api.feed("eve", 3, first.next());
        assertThat(first.texts()).containsExactly("f5", "f4", "f3");
        assertThat(second.texts()).containsExactly("f2", "f1", "f0");
    }
}
