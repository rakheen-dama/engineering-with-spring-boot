package com.engineeringwithspringboot.newsfeed.systemtests.ep03;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.time.Instant;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Episode 3: what a page costs must not depend on how many accounts the reader follows. */
abstract class PageCostContract extends SystemTest {

    private static final int AT_MOST = 8;

    private Map<String, Long> lastMeasured;

    /** feed.build */
    abstract String build();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.build", build());
    }

    @Test
    void aPageCostsTheSameForWhoeverFollowsAThousand() {
        follows("few", 10, 3);
        follows("many", 1_000, 1);
        awaitEmptyQueues();                                       // or their work would be counted with the pages'
        var few = costOfAPage("few");
        var many = costOfAPage("many");
        System.out.printf("episode 3, %s: DynamoDB requests for a page of 20: %d following 10, %d following 1,000%n",
                build(), few, many);
        assertThat(few).as("requests, following 10").isLessThanOrEqualTo(AT_MOST);
        assertThat(many).as("requests, following 1,000").isLessThanOrEqualTo(AT_MOST);
    }

    private void follows(String reader, int authors, int postsEach) {
        var names = IntStream.range(0, authors).mapToObj(i -> reader + "-author-" + i).toList();
        atOnce(names, author -> api.follow(reader, author));
        api.feed(reader);
        for (int i = 0; i < postsEach; i++) {
            atOnce(names, author -> post(author, "hello from " + author));
        }
    }

    /** The posts are still being copied at first, so it is measured until it is low enough, for at most half a minute. */
    private long costOfAPage(String reader) {
        long cost;
        var deadline = Instant.now().plusSeconds(30);
        do {
            cost = measure(reader);
        } while (cost > AT_MOST && Instant.now().isBefore(deadline));
        System.out.println("episode 3, " + build() + ", " + reader + ": " + lastMeasured);
        return cost;
    }

    private long measure(String reader) {
        assertThat(api.feed(reader)).as("a full page").hasSize(20);
        var before = system.requests();
        api.feed(reader);
        var requests = system.requestsSince(before);
        lastMeasured = requests;
        return requests.values().stream().mapToLong(Long::longValue).sum();
    }
}
