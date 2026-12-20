package com.engineeringwithspringboot.newsfeed.systemtests.ep11;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The requirement is an answer within 500 ms, also while a neighbour hangs: the call to it gets 200 of them. */
@Tag("timing")
class OutageLatencyTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.freezable(Service.FOLLOWS).set(Service.FEED, "feed.services.optional-timeout", "200ms")
                .set(Service.FEED, "feed.celebrity-list-ttl", "1ms");
    }

    @Test
    void everyReadAnswersInTime() {
        activeReader("ada", "bob");
        post("bob", "b1");
        eventually("before", () -> stored("ada").size(), 1);
        for (int i = 0; i < 50; i++) {
            top("ada", 1);                                    // a warm JVM
        }
        system.freeze();
        try {
            for (int i = 0; i < 20; i++) {
                long start = System.nanoTime();
                assertThat(top("ada", 1)).containsExactly("b1");
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(500));
            }
            // Somebody who hasn't been here for long: their feed can't be built now, and they aren't kept waiting for it.
            for (int i = 0; i < 5; i++) {
                long start = System.nanoTime();
                assertThat(api.feed("returning-" + i, 1, null).partial()).isTrue();
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(500));
            }
        } finally {
            system.thaw();
        }
    }
}
