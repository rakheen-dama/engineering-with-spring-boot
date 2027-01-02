package com.engineeringwithspringboot.showcase.instagram.feed.read;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Calls;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Containers;
import com.engineeringwithspringboot.showcase.instagram.feed.support.FeedTest;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Neighbours.Neighbour;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Stores;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;

/** contracts/feeds.md, "What a page answers": what happens when something is away, and that nobody waits long for it. */
class PartialFeedTest extends FeedTest {

    private static final Duration WITHIN_A_SECOND = Duration.ofSeconds(1);

    static Stream<Arguments> waysToBeAway() {
        return Stream.of(way("stopped", Neighbour::stop), way("frozen", Neighbour::freeze), way("trickling", Neighbour::trickle),
                way("503", n -> n.refuse(503)), way("500", n -> n.refuse(500)), way("401", n -> n.refuse(401)), way("403", n -> n.refuse(403)));
    }

    private static Arguments way(String name, Consumer<Neighbour> how) {
        return Arguments.argumentSet(name, how);
    }

    @ParameterizedTest
    @MethodSource("waysToBeAway")
    void withoutFollowServiceTheStoredPostsAreThereWithinASecond(Consumer<Neighbour> how) {
        var ben = somebody("ben");
        var star = somebody("star");
        NEIGHBOURS.popular(star);
        var ana = reader("ana", ben, star);
        PostRef newer = post(ben, 3), older = post(ben, 1), stars = post(star, 2);
        entries.add(ana, List.of(newer, older));
        var back = somebody("back");                                    // whose feed would have to be built
        NEIGHBOURS.follow(back, ben);
        feed(reader("warm", ben), "");

        how.accept(NEIGHBOURS.followService);
        try {
            var page = feed(ana, "?limit=2");
            assertThat(items(page)).isEqualTo(ids(newer, older));
            assertThat(page.get("partial").asBoolean()).isTrue();
            assertThat(page.get("missing").asString()).isEqualTo("popular-accounts");
            assertThat(page.get("source").asString()).isEqualTo("stored");
            assertThat(page.get("nextCursor").asString()).isEqualTo(older.postId());
            assertThat(facts(page)).contains("follow-service didn't answer: popular accounts may be missing");
            var newest = newest(ana);
            assertThat(newest.get("partial").asBoolean()).isTrue();
            assertThat(items(newest)).isEqualTo(ids(newer, older));
            var unbuilt = feed(back, "");
            assertThat(unbuilt.get("missing").asString()).isEqualTo("older-posts");
            assertThat(items(unbuilt)).isEmpty();

            assertThat(quickest(() -> feed(ana, "?limit=2"))).isLessThan(WITHIN_A_SECOND);
            assertThat(quickest(() -> feed(back, ""))).isLessThan(WITHIN_A_SECOND);
            assertThat(quickest(() -> newest(ana))).isLessThan(WITHIN_A_SECOND);
        } finally {
            if (isStopped()) {
                NEIGHBOURS.followService.start();
            }
            NEIGHBOURS.followService.well();
        }
        var whole = feed(ana, "?limit=3");
        assertThat(items(whole)).isEqualTo(ids(newer, stars, older));
        assertThat(whole.get("partial").asBoolean()).isFalse();
    }

    private static boolean isStopped() {
        try (var _ = new Socket("127.0.0.1", URI.create(NEIGHBOURS.followService.url()).getPort())) {
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    /** Of five, because this laptop does other things too. */
    private static Duration quickest(Runnable page) {
        return IntStream.range(0, 5).mapToObj(i -> {
            long began = System.nanoTime();
            page.run();
            return Duration.ofNanos(System.nanoTime() - began);
        }).min(Duration::compareTo).orElseThrow();
    }

    /** One question too many would take the second away: without follow-service the whole feed isn't tried either. */
    @Test
    void afterTheFirstFailureNothingElseIsAskedOfFollowService() {
        var ana = reader("ana", somebody("ben"));
        NEIGHBOURS.followService.refuse(503);
        assertThat(feed(ana, "").get("missing").asString()).isEqualTo("popular-accounts");
        assertThat(NEIGHBOURS.asked("GET /internal/people/" + ana + "/.*")).hasSize(1);
    }

    @Test
    void withoutThePopularAccountsPosts() {
        var ben = somebody("ben");
        var star = somebody("star");
        NEIGHBOURS.popular(star);
        var ana = reader("ana", ben, star);
        var bens = post(ben, 1);
        entries.add(ana, List.of(bens));
        NEIGHBOURS.postService.freeze("GET /internal/authors/.*");
        var page = feed(ana, "");
        assertThat(items(page)).isEqualTo(ids(bens));
        assertThat(page.get("missing").asString()).isEqualTo("popular-accounts");
        assertThat(facts(page)).contains("post-service didn't answer: popular accounts may be missing");
    }

    @Test
    void withoutPostServiceItSaysSo() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        entries.add(ana, List.of(post(ben, 1)));
        for (Consumer<Neighbour> how : List.<Consumer<Neighbour>>of(Neighbour::freeze, n -> n.refuse(503))) {
            how.accept(NEIGHBOURS.postService);
            var reply = api.get(ana, "/api/feed?limit=1");
            assertThat(reply.status()).isEqualTo(503);
            assertThat(reply.code()).isEqualTo("posts-unavailable");
            assertThat(reply.headers().firstValue("Retry-After")).contains("1");
            assertThat(newest(ana).get("partial").asBoolean()).as("the ids need no posts").isFalse();
            NEIGHBOURS.postService.well();
        }
    }

    /** Gap 6: 503 and not 500, within the 4 s of contracts/README.md, and everything is as before afterwards. */
    @Test
    void withoutDynamoDbItSaysSo() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var post = post(ben, 1);
        entries.add(ana, List.of(post));
        Containers.pause(Stores.DYNAMODB);
        try {
            for (var path : List.of("/api/feed", "/api/feed/newest", "/api/posts/" + post.postId() + "/copies")) {
                long began = System.nanoTime();
                var reply = api.get(ana, path);
                assertThat(reply.status()).as(path).isEqualTo(503);
                assertThat(reply.code()).isEqualTo("database-unavailable");
                assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(4));
            }
        } finally {
            Containers.goOn(Stores.DYNAMODB);
        }
        assertThat(items(feed(ana, "?limit=1"))).isEqualTo(ids(post));
    }

    @Test
    void withoutSqsNobodyNotices() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var post = post(ben, 1);
        entries.add(ana, List.of(post));
        Containers.pause(Stores.SQS);
        try {
            assertThat(items(feed(ana, "?limit=1"))).isEqualTo(ids(post));
            assertThat(items(newest(ana))).isEqualTo(ids(post));
        } finally {
            Containers.goOn(Stores.SQS);
        }
    }

    /** It goes away between the first read and the second. */
    @Test
    void dynamoDbGoesInTheMiddle() {
        var ana = reader("ana", somebody("ben"));
        try (var _ = Calls.before(call -> call instanceof QueryRequest, call -> {
            throw SdkClientException.create("gone (test)");
        })) {
            assertThat(api.get(ana, "/api/feed").code()).isEqualTo("database-unavailable");
        }
    }
}
