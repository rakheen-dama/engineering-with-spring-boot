package com.engineeringwithspringboot.newsfeed.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Episode 7: an account with more followers than it makes sense to copy a post to (here: 100). */
abstract class CelebrityContract extends SystemTest {

    /** feed.celebrities */
    abstract String celebrities();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.celebrities", celebrities())
                .set(Service.FOLLOWS, "follows.celebrity-threshold", 100);
    }

    @Test
    void aCelebritysPostIsCopiedToNobodyAndSeenByEverybody() {
        var fans = audience("fan", 150, "star");
        activeReader("fan0", "bob");
        post("bob", "b1");
        awaitWorkers();

        var first = post("star", "s1");
        post("bob", "b2");
        var second = post("star", "s2");
        eventually("bob and the star, in order", () -> api.scroll("fan0", 2), List.of("s2", "b2", "s1", "b1"));
        atOnce(fans, fan -> eventually(fan, () -> top(fan, 1), List.of("s2")));
        eventually("bob's copy", () -> stored("fan0").size() >= 2, true);
        awaitWorkers();

        long copies = fans.stream().flatMap(fan -> stored(fan).stream()).filter(Set.of(first, second)::contains).count();
        System.out.printf("episode 7, %s: %d feed entries for 2 posts of an account with 150 followers%n",
                celebrities(), copies);
        assertThat(copies).as("entries written for the star's posts").isZero();
    }
}
