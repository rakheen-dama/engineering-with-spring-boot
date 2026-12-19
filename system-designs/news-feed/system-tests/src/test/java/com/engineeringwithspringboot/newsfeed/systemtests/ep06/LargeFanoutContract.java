package com.engineeringwithspringboot.newsfeed.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.Gate;
import com.engineeringwithspringboot.newsfeed.systemtests.support.Workers;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Episode 6: one message may stand for hundreds of followers, or for a great many. One worker thread per queue. */
abstract class LargeFanoutContract extends SystemTest {

    private static final int FOLLOWERS = 2_000;
    private static final int CHUNK = 500;

    private final Workers workers = new Workers();

    /** feed.jobs */
    abstract String jobs();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.jobs", jobs()).set(Service.FEED, "feed.chunk-size", CHUNK)
                .set(Service.FEED, "feed.queues.threads", 1).set(Service.FEED, "feed.queues.visibility", "5s")
                .bean(Service.FEED, workers);
    }

    @AfterEach
    void leaveTheWorkersAlone() {
        workers.onCopies((post, feeds) -> { });
    }

    /** The worker dies with 1,700 of 2,000 feeds written. How many are written again? */
    @Test
    void aCrashRepeatsAtMostOneChunk() {
        var followers = audience("fan", FOLLOWERS, "star");
        awaitWorkers();
        var copied = new AtomicInteger();
        workers.onCopies((post, feeds) -> {
            if (post.authorId().equals("star") && copied.getAndAdd(feeds) == 1_700) {
                throw new IllegalStateException("the worker died here (test)");
            }
        });

        double before = system.feedWriteUnits();
        var id = post("star", "to all of you");
        within(Duration.ofSeconds(60), "followers without the post", () -> {
            var without = new AtomicInteger();
            atOnce(followers, f -> {
                if (!stored(f).contains(id)) {
                    without.incrementAndGet();
                }
            });
            return without.get();
        }, 0);
        double copies = system.feedWriteUnits() - before;
        System.out.printf("episode 6, %s: %.0f feed entries written for %d followers, with a crash after 1,700%n",
                jobs(), copies, FOLLOWERS);
        assertThat(copies).as("entries written").isLessThanOrEqualTo(FOLLOWERS + CHUNK);
    }

    @Test
    void aSmallAuthorsPostDoesNotWaitForALargeOne() {
        audience("crowd", CHUNK + 100, "idol");
        activeReader("ada", "bob");
        awaitWorkers();                                       // no backfill left that could bring bob's next post
        post("bob", "earlier");
        eventually("ada's feed", () -> stored("ada").size(), 1);
        var gate = new Gate();
        workers.onCopies((post, feeds) -> {
            if (post.authorId().equals("idol")) {
                gate.pass();
            }
        });
        try {
            post("idol", "to all of you");
            gate.awaitArrival();                              // a worker is in the middle of the large fan-out
            post("bob", "to the two of you");
            eventually("ada's feed meanwhile", () -> top("ada", 1), List.of("to the two of you"));
        } finally {
            gate.open();
        }
    }
}
