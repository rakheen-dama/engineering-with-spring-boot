package com.engineeringwithspringboot.newsfeed.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** Episode 1: the whole system, end to end: post, follow, read the feed, page through it. */
class BaselineTest extends SystemTest {

    @Test
    void theFeedHasThePostsOfThoseIFollowNewestFirst() {
        activeReader("ada", "bob", "cleo");
        post("bob", "b1");
        post("cleo", "c1");
        post("bob", "b2");
        post("dan", "nobody follows dan");

        eventually("ada's feed", () -> top("ada", 3), List.of("b2", "c1", "b1"));
        assertThat(api.scroll("ada", 2)).as("page by page").containsExactly("b2", "c1", "b1");
        assertThat(api.feed("bob")).as("bob follows nobody").isEmpty();
    }

    @Test
    void followingTwiceIsFollowingOnce() {
        api.follow("eve", "finn");
        api.follow("eve", "finn");
        activeReader("eve");
        post("finn", "f1");
        eventually("eve's feed", () -> api.feed("eve"), List.of("f1"));
    }

    @Test
    void onlyTheAuthorEditsAPost() {
        var id = post("gus", "draft");
        assertThat(api.call(HttpMethod.PUT, "hal", "/posts/" + id, Map.of("content", "mine")).status())
                .isEqualTo(403);
        assertThat(api.call(HttpMethod.PUT, "gus", "/posts/none", Map.of("content", "x")).status())
                .isEqualTo(404);
        api.edit("gus", id, "final");
    }

    @Test
    void theServicesOwnEndpointsAreNotReachableFromOutside() {
        for (var path : List.of("/internal/users/bob/followers?limit=10", "/internal/stats",
                "/feed/../internal/stats", "/posts/%2e%2e/internal/stats", "/posts/..;/internal/stats")) {
            assertThat(api.call(HttpMethod.GET, "mallory", path, null).status()).as(path).isGreaterThanOrEqualTo(400);
        }
    }

    @Test
    void whatMakesNoSenseIsRefused() {
        assertThat(api.tryPost("ada", " ").status()).as("an empty post").isEqualTo(400);
        assertThat(api.tryPost("ada", "x".repeat(2_001)).status()).as("a post too long").isEqualTo(400);
        assertThat(api.call(HttpMethod.PUT, "ada", "/users/ada/follow", null).status()).as("herself").isEqualTo(400);
        assertThat(api.call(HttpMethod.GET, "ada", "/feed?cursor=yesterday", null).status()).as("cursor").isEqualTo(400);
        assertThat(api.call(HttpMethod.GET, "ada", "/feed?pageSize=51", null).status()).as("page size").isEqualTo(400);
    }
}
