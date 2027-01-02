package com.engineeringwithspringboot.showcase.instagram.post.posts;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.post.support.Api;
import com.engineeringwithspringboot.showcase.instagram.post.support.Contract;
import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import com.engineeringwithspringboot.showcase.instagram.post.support.StorageServer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.dynamodb.model.PutRequest;
import software.amazon.awssdk.services.dynamodb.model.WriteRequest;
import tools.jackson.databind.JsonNode;

/** Posts as everybody reads them, and as feed-service asks for them. */
class ReadingTest extends PostTest {

    @Autowired
    private PostTable table;

    @Test
    void aPostIsWhatTheContractShows() {
        var photo = ben.post();
        var draft = ben.processing();
        var video = ben.ready(draft, "ready-video").text("postId");

        var answer = api.get(somebody().id(), "/api/posts/" + photo);
        Contract.fits("get", "/api/posts/{postId}", answer);
        assertThat(answer.text("authorId")).isEqualTo(ben.id());
        assertThat(answer.text("caption")).isEqualTo("A caption");
        assertThat(Instant.parse(answer.text("createdAt"))).isEqualTo(Ids.timeOf(photo));
        assertThat(answer.body().required("video").isNull()).isTrue();
        assertThat(answer.body().at("/facts/0/key").asString()).isEqualTo("cache");

        var moving = api.get(ben.id(), "/api/posts/" + video);
        Contract.fits("get", "/api/posts/{postId}", moving);
        assertThat(moving.body().at("/video/playlistUrl").asString()).isEqualTo(StorageServer.edge() + "/media/" + draft + "/master.m3u8");
        assertThat(moving.body().at("/pictures/0/webpUrl").asString()).isEqualTo(StorageServer.edge() + "/media/" + draft + "/320.webp");
        assertThat(moving.body().at("/video/qualities/0").toString())
                .isEqualTo("{\"name\":\"720p\",\"width\":1280,\"height\":720,\"bitsPerSecond\":2969027}");
        isProblem(api.get(ben.id(), "/api/posts/" + Ids.timed(Instant.now())), 404, "not-found");
        isProblem(api.get(ben.id(), "/api/posts/not-an-id"), 404, "not-found");
    }

    @Test
    void aPersonsPostsInPages() {
        var ids = write(ben.id(), 45, Instant.now().minusSeconds(1000));
        var seen = new ArrayList<String>();
        var first = api.get(ben.id(), "/api/people/" + ben.id() + "/posts");
        Contract.fits("get", "/api/people/{personId}/posts", first);
        assertThat(first.body().required("total").asInt()).isEqualTo(45);
        seen.addAll(ids(first.body()));
        assertThat(seen).hasSize(20);
        var second = api.get(ben.id(), "/api/people/" + ben.id() + "/posts?limit=20&cursor=" + first.text("nextCursor"));
        assertThat(second.body().required("total").isNull()).isTrue();
        seen.addAll(ids(second.body()));
        var third = api.get(ben.id(), "/api/people/" + ben.id() + "/posts?limit=5&cursor=" + second.text("nextCursor"));
        seen.addAll(ids(third.body()));
        assertThat(third.body().required("nextCursor").isNull()).as("the last page, full as it is").isTrue();
        assertThat(seen).isEqualTo(ids.reversed());

        var nobody = api.get(ben.id(), "/api/people/nobody-here/posts");
        Contract.fits("get", "/api/people/{personId}/posts", nobody);
        assertThat(nobody.body().required("items")).isEmpty();
        assertThat(nobody.body().required("total").asInt()).isZero();
        isInvalid(api.get(ben.id(), "/api/people/Nobody/posts"), "personId");
        isInvalid(api.get(ben.id(), "/api/people/" + ben.id() + "/posts?limit=51"), "limit");
        isInvalid(api.get(ben.id(), "/api/people/" + ben.id() + "/posts?cursor=x"), "cursor");
    }

    @Test
    void aThousandMeansThatOrMore() {
        write(ben.id(), 1_003, Instant.now().minusSeconds(5000));
        assertThat(api.get(ben.id(), "/api/people/" + ben.id() + "/posts?limit=1").body().required("total").asInt()).isEqualTo(1_000);
    }

    @Test
    void aBatchForAFeed() {
        var ids = write(ben.id(), 100, Instant.now().minusSeconds(1000));
        var unknown = Ids.timed(Instant.now());
        var asked = new ArrayList<>(ids.subList(0, 98));
        asked.add(unknown);
        asked.add(ids.getFirst());
        var answer = batch(asked);
        Contract.fits("post", "/internal/posts/batch", answer);
        assertThat(ids(answer.body())).containsExactlyInAnyOrderElementsOf(ids.subList(0, 98));
        assertThat(answer.body().at("/cache/loaded").asInt() + answer.body().at("/cache/hits").asInt()).isEqualTo(98);
        assertThat(answer.body().at("/items/0").has("facts")).isFalse();

        var none = batch(List.of());
        Contract.fits("post", "/internal/posts/batch", none);
        assertThat(none.body().toString()).isEqualTo("{\"items\":[],\"cache\":{\"node\":null,\"hits\":0,\"loaded\":0}}");
        isInvalid(batch(IntStream.range(0, 101).mapToObj(i -> unknown).toList()), "postIds");
        isInvalid(batch(List.of(unknown, "x")), "postIds[1]");
    }

    @Test
    void oneAuthorsPostsForAFeed() {
        var ids = write(ben.id(), 10, Instant.now().minusSeconds(1000));
        var answer = api.send("GET", FEED, null, "/internal/authors/" + ben.id() + "/posts?limit=3&before=" + ids.get(5), null);
        Contract.fits("get", "/internal/authors/{authorId}/posts", answer);
        assertThat(answer.body().required("items").valueStream().map(item -> item.required("postId").asString()))
                .containsExactly(ids.get(4), ids.get(3), ids.get(2));
        isInvalid(api.send("GET", FEED, null, "/internal/authors/" + ben.id() + "/posts", null), "limit");
        isInvalid(api.send("GET", FEED, null, "/internal/authors/" + ben.id() + "/posts?limit=201", null), "limit");
    }

    private Api.Reply batch(List<String> ids) {
        return api.send("POST", FEED, null, "/internal/posts/batch",
                "{\"postIds\":" + ids.stream().map(id -> "\"" + id + "\"").collect(Collectors.joining(",", "[", "]")) + "}");
    }

    private static List<String> ids(JsonNode page) {
        return page.required("items").valueStream().map(item -> item.required("id").asString()).toList();
    }

    /** Rows as the service writes them, the oldest first. */
    private List<String> write(String author, int n, Instant from) {
        var ids = IntStream.range(0, n).mapToObj(i -> Ids.timed(from.plusMillis(i))).toList();
        for (int i = 0; i < n; i += 25) {
            var some = ids.subList(i, Math.min(n, i + 25)).stream().map(id -> WriteRequest.builder().putRequest(PutRequest.builder()
                    .item(table.row(id, author, "", Kind.PHOTO, Posts.photo(), "74784566-a7e2-847d-a22d-52f383469a75")).build()).build()).toList();
            dynamoDb.batchWriteItem(b -> b.requestItems(Map.of("posts", some)));
        }
        return ids;
    }
}
