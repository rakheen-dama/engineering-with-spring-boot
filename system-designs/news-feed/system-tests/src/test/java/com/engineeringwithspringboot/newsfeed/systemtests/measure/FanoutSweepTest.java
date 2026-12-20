package com.engineeringwithspringboot.newsfeed.systemtests.measure;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsfeed.follows.stream.StreamRelay;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Episodes 6 and 7: what one post costs, by the number of followers, if it is copied to all of them. */
@Tag("measurement")
class FanoutSweepTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.celebrities", "push");
    }

    @Test
    void sweep() throws IOException {
        system.bean(Service.FOLLOWS, StreamRelay.class).stop();            // the follows below are only a backdrop
        var table = new Table("followers", "chunk messages", "feed entries (write units)", "read units (who is active)",
                "until the last follower has it");
        for (int n : List.of(100, 1_000, 10_000, 100_000)) {
            var author = "author-" + n;
            var followers = IntStream.range(0, n).mapToObj(i -> "follower-" + n + "-" + i).toList();
            try (var seed = new Seed(system)) {
                seed.follow(followers, List.of(author));
                seed.active(followers, clock.millis());
            }
            double entries = system.feedWriteUnits();
            double reads = system.feedCost("BatchGetItem readers").units();
            long start = System.nanoTime();
            post(author, "to " + n);
            within(Duration.ofMinutes(5), "copied to all", () -> system.feedWriteUnits() - entries, (double) n);
            table.row(n, n <= 500 ? 0 : (n + 499) / 500, "%.0f".formatted(system.feedWriteUnits() - entries),
                    "%.0f".formatted(system.feedCost("BatchGetItem readers").units() - reads),
                    "%.1f s".formatted((System.nanoTime() - start) / 1e9));
        }
        table.write("fanout");
    }
}
