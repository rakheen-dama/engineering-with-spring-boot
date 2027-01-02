package com.engineeringwithspringboot.showcase.instagram.feed.read;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Contracts;
import com.engineeringwithspringboot.showcase.instagram.feed.support.FeedTest;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** contracts/vectors/pages.json, through the API: what is stored is in DynamoDB, the rest at the neighbours. */
class PageVectorsTest extends FeedTest {

    static Stream<JsonNode> cases() {
        return Contracts.json("vectors/pages.json").get("cases").valueStream();
    }

    @ParameterizedTest
    @MethodSource("cases")
    void aPage(JsonNode c) {
        var ana = reader("ana");
        var ben = somebody("ben");
        var star = somebody("star");
        NEIGHBOURS.popular(star);
        NEIGHBOURS.follow(ana, ben);
        var popular = names(c.get("popular"));
        if (!popular.isEmpty()) {
            NEIGHBOURS.follow(ana, star);
        }
        var posts = new TreeMap<String, PostRef>();                     // by their names in the vector, p00 to p09
        Stream.concat(names(c.get("stored")).stream(), names(c.get("everything")).stream()).distinct().forEach(name ->
                posts.put(name, post(popular.contains(name) ? star : ben, Integer.parseInt(name.substring(1)))));
        if (names(c.get("everything")).isEmpty() && names(c.get("stored")).isEmpty()) {
            NEIGHBOURS.unfollow(ana, ben);
        }
        entries.add(ana, names(c.get("stored")).stream().map(posts::get).toList());
        var floor = c.get("floor").asString();
        if (!floor.isEmpty()) {
            readers.raiseFloor(ana, posts.get(floor).postId());
        }
        if (c.get("popular").isNull()) {
            NEIGHBOURS.followService.refuse(503);
        } else if (c.get("everything").isNull()) {
            NEIGHBOURS.postService.refuse(503, "POST /internal/authors/posts");
        }

        var cursor = c.get("cursor").asString(null);
        var page = feed(ana, "?limit=" + c.get("limit").asInt() + (cursor == null ? "" : "&cursor=" + id(posts, cursor)));

        var expected = c.get("page");
        assertThat(items(page)).isEqualTo(names(expected.get("items")).stream().map(name -> posts.get(name).postId()).toList());
        assertThat(page.get("source")).isEqualTo(expected.get("source"));
        assertThat(page.get("partial")).isEqualTo(expected.get("partial"));
        assertThat(page.get("missing")).isEqualTo(expected.get("missing"));
        var next = expected.get("nextCursor").asString(null);
        assertThat(page.get("nextCursor").asString(null)).isEqualTo(next == null ? null : posts.get(next).postId());
        assertThat(page.get("facts").valueStream().map(fact -> fact.get("key").asString()))
                .contains(expected.get("partial").asBoolean() ? "feed-partial" : "feed-" + expected.get("source").asString());
    }

    /** The cursor may be a post that isn't there any more: then its place is what counts. */
    private String id(Map<String, PostRef> posts, String name) {
        return posts.containsKey(name) ? posts.get(name).postId() : post(somebody("gone"), Integer.parseInt(name.substring(1))).postId();
    }

    private static List<String> names(JsonNode list) {
        return list.isNull() ? List.of() : list.valueStream().map(JsonNode::asString).toList();
    }
}
