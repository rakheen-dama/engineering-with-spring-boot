package com.engineeringwithspringboot.newsfeed.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.Gate;
import com.engineeringwithspringboot.newsfeed.systemtests.support.Workers;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Episode 8: somebody follows an author who has been posting for a while. */
abstract class NewFollowContract extends SystemTest {

    private final Workers workers = new Workers();

    /** feed.on-follow */
    abstract String onFollow();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.on-follow", onFollow()).bean(Service.FEED, workers);
    }

    @AfterEach
    void leaveTheWorkersAlone() {
        workers.onBackfill(() -> { });
    }

    @Test
    void theirRecentPostsShowUp() {
        activeReader("ada", "bob");
        post("bob", "b1");
        post("bob", "b2");
        post("cleo", "c1");
        post("bob", "b3");
        post("cleo", "c2");
        eventually("before", () -> stored("ada").size(), 3);

        api.follow("ada", "cleo");
        eventually("after", () -> top("ada", 3), List.of("c2", "b3", "c1"));
    }

    @Test
    void aPostMadeMeanwhileIsThereOnce() {
        activeReader("eve", "finn");
        post("finn", "f1");
        post("gus", "g1");
        eventually("before", () -> stored("eve").size(), 1);
        var gate = new Gate();
        workers.onBackfill(gate::pass);
        try {
            api.follow("eve", "gus");
            gate.awaitArrival();                              // gus' posts were read, and are not in eve's feed yet
            post("gus", "g2");
            eventually("copied", () -> top("eve", 1), List.of("g2"));
        } finally {
            gate.open();
        }
        eventually("everything, once", () -> top("eve", 3), List.of("g2", "g1", "f1"));
        assertThat(stored("eve")).hasSize(3);
    }
}
