package com.engineeringwithspringboot.newsfeed.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.Gate;
import com.engineeringwithspringboot.newsfeed.systemtests.support.Workers;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Episode 4: posting must not depend on how many feeds the post goes into, or on whether anybody can write them now. */
abstract class PostingContract extends SystemTest {

    private final Workers workers = new Workers();

    /** posts.publish */
    abstract String publish();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.POSTS, "posts.publish", publish())
                .set(Service.POSTS, "posts.feed-timeout", "2s").bean(Service.FEED, workers);
    }

    @Test
    void aPostIsAcceptedWhileFeedServiceIsDownAndArrivesLater() {
        activeReader("ada", "bob");
        post("bob", "before");
        eventually("ada's feed", () -> stored("ada").size(), 1);

        clock.advance(Duration.ofSeconds(1));                  // within one millisecond, ids are in no order
        system.stop(Service.FEED);
        var answer = api.tryPost("bob", "during the outage");
        system.start(Service.FEED);

        assertThat(answer.status()).as("posting during the outage").isEqualTo(201);
        eventually("ada's feed after it", () -> top("ada", 1), List.of("during the outage"));
    }

    @Test
    void theAuthorDoesNotWaitForTheFeeds() {
        activeReader("eve", "finn");
        var gate = new Gate();
        workers.onCopies((post, feeds) -> {
            if (post.authorId().equals("finn")) {
                gate.pass();
            }
        });
        try {
            assertThat(api.tryPost("finn", "hello").status()).as("posted while no feed could be written").isEqualTo(201);
        } finally {
            gate.open();
        }
        eventually("eve's feed", () -> stored("eve").size(), 1);
    }
}
