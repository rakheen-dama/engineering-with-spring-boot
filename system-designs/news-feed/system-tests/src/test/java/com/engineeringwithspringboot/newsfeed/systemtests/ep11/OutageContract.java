package com.engineeringwithspringboot.newsfeed.systemtests.ep11;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.junit.jupiter.api.Test;

/** Episode 11: follow-service hangs. The feed is stored in feed-service; only the celebrities' posts need the other. */
abstract class OutageContract extends SystemTest {

    /** feed.on-outage */
    abstract String onOutage();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.on-outage", onOutage()).freezable(Service.FOLLOWS)
                .set(Service.FEED, "feed.services.optional-timeout", "200ms")
                .set(Service.FEED, "feed.celebrity-list-ttl", "1ms")
                .set(Service.FOLLOWS, "follows.celebrity-threshold", 5);
    }

    @Test
    void theFeedIsThereWithoutFollowServiceAndWholeAfterwards() {
        audience("fan", 5, "star");
        activeReader("ada", "bob", "star");
        post("bob", "b1");
        post("bob", "b2");
        post("star", "s1");
        eventually("bob's posts are copied", () -> stored("ada").size(), 2);
        eventually("before", () -> top("ada", 3), List.of("s1", "b2", "b1"));

        system.freeze();
        try {
            var answer = api.call(HttpMethod.GET, "ada", "/feed?pageSize=2", null);
            assertThat(answer.status()).as("the feed during the outage").isEqualTo(200);
            assertThat(answer.body().get("items").valueStream().map(i -> i.get("content").asString()))
                    .containsExactly("b2", "b1");
            assertThat(answer.body().get("partial").asBoolean()).as("and it says that something is missing").isTrue();
        } finally {
            system.thaw();
        }
        eventually("after", () -> top("ada", 3), List.of("s1", "b2", "b1"));
    }
}
