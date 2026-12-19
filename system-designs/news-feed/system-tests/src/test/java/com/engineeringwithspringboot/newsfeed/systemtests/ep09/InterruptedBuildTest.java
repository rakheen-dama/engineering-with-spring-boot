package com.engineeringwithspringboot.newsfeed.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * Building a returning reader's feed starts with marking them as active, so from then on new posts are copied. If the
 * build fails after that, the feed has a hole that looks like a feed: the next visit has to build it again.
 */
class InterruptedBuildTest extends SystemTest {

    @Test
    void aBuildThatFailedIsDoneAgain() {
        activeReader("ada", "bob");
        post("bob", "long ago");
        eventually("ada's feed", () -> stored("ada").size(), 1);
        clock.advance(Duration.ofDays(31));
        post("bob", "while away");
        awaitWorkers();

        system.stop(Service.POSTS);
        assertThat(api.call(HttpMethod.GET, "ada", "/feed", null).status())
                .as("without any posts").isEqualTo(503);
        system.start(Service.POSTS);
        var id = post("bob", "back again");
        eventually("copied to ada, who is active", () -> stored("ada").getFirst(), id);

        assertThat(top("ada", 2)).containsExactly("back again", "while away");
    }
}
