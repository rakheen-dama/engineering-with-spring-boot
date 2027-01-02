package com.engineeringwithspringboot.showcase.instagram.post.posts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.engineeringwithspringboot.showcase.instagram.post.support.Api;
import com.engineeringwithspringboot.showcase.instagram.post.support.Contract;
import com.engineeringwithspringboot.showcase.instagram.post.support.Dynamo;
import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import com.engineeringwithspringboot.showcase.instagram.post.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.post.support.Seen;
import com.engineeringwithspringboot.showcase.instagram.post.support.Together;
import com.engineeringwithspringboot.showcase.instagram.post.support.Traces;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.WriteRequest;
import tools.jackson.databind.json.JsonMapper;

/** Building a feed on reading. */
class AuthorsPostsTest extends PostTest {

    @Autowired
    private Traces traces;
    @Autowired
    private JsonMapper json;

    @Test
    void theNewestOfAllTogether() {
        var authors = IntStream.range(0, 40).mapToObj(i -> somebody().id()).toList();
        var all = new ArrayList<String>();
        var from = Instant.now().minusSeconds(1000);
        for (int i = 0; i < 240; i++) {
            var id = Ids.timed(from.plusMillis(i));
            var author = authors.get(i * 7 % 40);
            dynamoDb.putItem(b -> b.tableName("posts").item(Dynamo.row("post_id", id, "author_id", author)));
            all.add(id);
        }
        Collections.reverse(all);
        var twice = new ArrayList<>(authors);
        twice.add(authors.getFirst());

        assertThat(ask(twice, null, 50)).isEqualTo(all.subList(0, 50));
        assertThat(ask(authors, all.get(49), 50)).isEqualTo(all.subList(50, 100));
        assertThat(ask(authors, null, 200)).isEqualTo(all.subList(0, 200));
        assertThat(ask(authors, all.getLast(), 200)).isEmpty();
        assertThat(ask(List.of(), null, 10)).isEmpty();
    }

    /** As many as the contract allows, and with the longest names. */
    @Test
    void aThousandAuthors() {
        assertThat(ask(IntStream.range(0, 1000).mapToObj("abcdefghijklmnopqrstuvwxyz-%05d"::formatted).toList(), null, 20)).isEmpty();
        isInvalid(send(IntStream.range(0, 1001).mapToObj("a%04d"::formatted).toList(), null, 20), "authorIds");
        isInvalid(send(List.of("ana", "No Name"), null, 20), "authorIds[1]");
        isInvalid(send(List.of("ana"), null, 0), "limit");
        isInvalid(send(List.of("ana"), "yesterday", 1), "before");
    }

    /** More authors than queries at once, each with posts, and more posts than are asked for. */
    @Test
    void thirtyTwoQueriesAtATime() {
        var authors = IntStream.range(0, 200).mapToObj(i -> ben.id() + "-" + i).toList();
        var all = new ArrayList<String>();
        var from = Instant.now().minusSeconds(1000);
        for (int i = 0; i < 600; i += 25) {
            var some = IntStream.range(i, i + 25).mapToObj(n -> {
                all.add(Ids.timed(from.plusMillis(n)));
                return WriteRequest.builder().putRequest(r -> r.item(Dynamo.row("post_id", all.getLast(), "author_id", authors.get(n * 7 % 200)))).build();
            }).toList();
            dynamoDb.batchWriteItem(b -> b.requestItems(Map.of("posts", some)));
        }
        Collections.reverse(all);

        var thirtyTwo = new CountDownLatch(32);
        var inside = new AtomicInteger();
        var most = new AtomicInteger();
        var counted = Seen.client(DynamoDbClient.class, dynamoDb, (method, arguments, real) -> {
            most.accumulateAndGet(inside.incrementAndGet(), Math::max);
            try {
                thirtyTwo.countDown();
                assertThat(thirtyTwo.await(10, TimeUnit.SECONDS)).isTrue();
                return real.go();
            } finally {
                inside.decrementAndGet();
            }
        });
        var newest = new AuthorsPosts(new PostTable(counted, traces, json)).newest(authors, null, 200);
        assertThat(newest).extracting(Post.Ref::postId).isEqualTo(all.subList(0, 200));
        assertThat(most).hasValue(32);
    }

    /** One query that fails, in whatever way, isn't an author without posts. */
    @Test
    void neverAPartOfIt() {
        for (var failure : List.of(new IllegalStateException("for this test"), new OutOfMemoryError("for this test"))) {
            var calls = new AtomicInteger();
            var broken = Seen.client(DynamoDbClient.class, dynamoDb, (method, arguments, real) -> {
                if (calls.incrementAndGet() == 3) {
                    throw failure;
                }
                return real.go();
            });
            var authorsPosts = new AuthorsPosts(new PostTable(broken, traces, json));
            assertThat(catchThrowable(() -> authorsPosts.newest(List.of("a1", "a2", "a3", "a4"), null, 10))).isSameAs(failure);
        }
    }

    /** Gap 7: piled up, they would take the memory that everybody's posts are read with. */
    @Test
    void fourAtATime() throws Exception {
        var inside = new CountDownLatch(AuthorsPosts.AT_ONCE);
        var goOn = new CountDownLatch(1);
        var slow = Seen.client(DynamoDbClient.class, dynamoDb, (method, arguments, real) -> {
            inside.countDown();
            goOn.await(30, TimeUnit.SECONDS);
            return real.go();
        });
        var authorsPosts = new AuthorsPosts(new PostTable(slow, traces, json));
        var four = Together.start(AuthorsPosts.AT_ONCE, i -> authorsPosts.newest(List.of(ben.id()), null, 10));
        try {
            assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(catchThrowable(() -> authorsPosts.newest(List.of(ben.id()), null, 10))).isInstanceOfSatisfying(Refused.class,
                    busy -> assertThat(busy.code()).isEqualTo(Refused.Code.BUSY));
        } finally {
            goOn.countDown();
        }
        Together.results(four);
        assertThat(authorsPosts.newest(List.of(ben.id()), null, 10)).as("a turn comes back").isEmpty();
    }

    private List<String> ask(List<String> authors, String before, int limit) {
        var answer = send(authors, before, limit);
        Contract.fits("post", "/internal/authors/posts", answer);
        return answer.body().required("items").valueStream().map(item -> item.required("postId").asString()).toList();
    }

    private Api.Reply send(List<String> authors, String before, int limit) {
        return api.send("POST", FEED, null, "/internal/authors/posts", "{\"authorIds\":"
                + authors.stream().map(id -> "\"" + id + "\"").collect(Collectors.joining(",", "[", "]"))
                + ",\"before\":" + (before == null ? null : "\"" + before + "\"") + ",\"limit\":" + limit + "}");
    }
}
