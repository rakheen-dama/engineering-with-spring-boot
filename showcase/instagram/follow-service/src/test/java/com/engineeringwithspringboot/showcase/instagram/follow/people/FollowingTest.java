package com.engineeringwithspringboot.showcase.instagram.follow.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Api;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Calls;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Contracts;
import com.engineeringwithspringboot.showcase.instagram.follow.support.FollowTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;
import software.amazon.awssdk.services.dynamodb.model.TransactionConflictException;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

/** The row and both counts, whatever happens at once or in between (contracts/dynamodb.md, "follow-service"). */
class FollowingTest extends FollowTest {

    @Test
    void aFollowAndAnUnfollowTwiceEachAreOnceEach() {
        var ana = somebody("ana");
        var ben = somebody("ben");
        for (int i = 0; i < 2; i++) {
            var reply = follow(ana, ben);
            assertThat(reply.status()).isEqualTo(200);
            assertThat(Contracts.answer("public-api", "follow", reply.body())).isEmpty();
            assertThat(reply.body().get("followedByMe").asBoolean()).isTrue();
            assertThat(reply.body().get("followers").asInt()).isEqualTo(1);
            assertThat(following(ana)).isEqualTo(1);
            assertThat(rowsTo(ben)).isEqualTo(1);
        }
        for (int i = 0; i < 2; i++) {
            var reply = unfollow(ana, ben);
            assertThat(reply.status()).isEqualTo(200);
            assertThat(Contracts.answer("public-api", "unfollow", reply.body())).isEmpty();
            assertThat(reply.body().get("followedByMe").asBoolean()).isFalse();
            assertThat(reply.body().get("followers").asInt()).isZero();
            assertThat(following(ana)).isZero();
            assertThat(rowsTo(ben)).isZero();
        }
    }

    @Test
    void theSameFollowTwentyTimesAtOnceCountsOnce() throws Exception {
        var ana = somebody("ana");
        var ben = somebody("ben");
        var replies = atOnce(IntStream.range(0, 20).<Callable<Api.Reply>>mapToObj(i -> () -> follow(ana, ben)).toList());
        assertThat(replies).extracting(Api.Reply::status).containsOnly(200);
        assertThat(followers(ben)).isEqualTo(1);
        assertThat(following(ana)).isEqualTo(1);
    }

    /** They all change the same account's row: DynamoDB lets one through and cancels the others, which try again. */
    @Test
    void manyWhoFollowTheSameAccountAtOnceAreAllCounted() throws Exception {
        var ben = somebody("ben");
        var fans = IntStream.range(0, 16).mapToObj(i -> somebody("fan")).toList();
        var replies = atOnce(fans.stream().<Callable<Api.Reply>>map(fan -> () -> follow(fan, ben)).toList());
        assertThat(replies).extracting(Api.Reply::status).containsOnly(200);
        assertThat(followers(ben)).isEqualTo(16);
        assertThat(rowsTo(ben)).isEqualTo(16);
        assertThat(account(ben)).containsKey("celebrity");
    }

    @Test
    void followsAndUnfollowsAtOnceLeaveTheCountsAtWhatTheRowsSay() throws Exception {
        var ana = somebody("ana");
        var ben = somebody("ben");
        for (int round = 0; round < 5; round++) {
            var replies = atOnce(IntStream.range(0, 10).<Callable<Api.Reply>>mapToObj(i -> () -> i % 2 == 0 ? follow(ana, ben) : unfollow(ana, ben)).toList());
            assertThat(replies).extracting(Api.Reply::status).containsOnly(200);
            assertThat(followers(ben)).isEqualTo(rowsTo(ben)).isBetween(0L, 1L);
            assertThat(following(ana)).isEqualTo(rowsTo(ben));
        }
    }

    /** Constructed, so that it doesn't depend on how DynamoDB Local puts requests in order. */
    @Test
    void aConflictIsTriedAgainEightTimesAndIsThenBusy() {
        var ana = somebody("ana");
        var ben = somebody("ben");
        try (var conflicts = Calls.before(call -> call instanceof TransactWriteItemsRequest, call -> {
            throw conflict();
        })) {
            var reply = follow(ana, ben);
            isProblem(reply, 503, "busy");
            assertThat(reply.headers().firstValue("Retry-After")).contains("1");
            assertThat(conflicts.seen()).hasSize(8);
        }
        assertThat(rowsTo(ben)).isZero();
        assertThat(follow(ana, ben).status()).isEqualTo(200);
    }

    @Test
    void whoIsntThere() {
        var ana = somebody("ana");
        isProblem(follow(ana, "nobody-here"), 404, "not-found");
        isProblem(unfollow(ana, "nobody-here"), 404, "not-found");
        isProblem(follow("nobody-here", ana), 401, "person-unknown");
        isProblem(unfollow("nobody-here", ana), 401, "person-unknown");
        isProblem(follow(ana, ana), 400, "invalid-request");
        isProblem(unfollow(ana, ana), 400, "invalid-request");
        isProblem(follow(ana, "Not-An-Id"), 400, "invalid-request");
        isProblem(follow(null, ana), 400, "invalid-request");
        assertThat(account("nobody-here")).as("a count doesn't make an account").isEmpty();
        assertThat(followers(ana)).isZero();
        assertThat(following(ana)).isZero();
    }

    // ── Popular ──

    @Test
    void popularFromTheThirdFollowerAndForGood() {
        var star = somebody("star");
        var fans = List.of(somebody("fan"), somebody("fan"), somebody("fan"));
        assertThat(follow(fans.get(0), star).body().get("popular").asBoolean()).isFalse();
        assertThat(follow(fans.get(1), star).body().get("popular").asBoolean()).isFalse();
        assertThat(follow(fans.get(2), star).body().get("popular").asBoolean()).isTrue();
        var left = unfollow(fans.get(2), star).body();
        assertThat(left.get("followers").asInt()).isEqualTo(2);
        assertThat(left.get("popular").asBoolean()).as("what was posted meanwhile was copied to nobody").isTrue();
    }

    /** The service dies after the follow was written and before the flag. Whoever follows next mends it: somebody else, or the same person again. */
    @Test
    void aCrashBetweenTheFollowAndTheFlagIsMendedByTheNextFollow() {
        for (boolean again : List.of(false, true)) {
            var star = somebody("star");
            follow(somebody("fan"), star);
            follow(somebody("fan"), star);
            var third = somebody("fan");
            try (var crash = Calls.before(this::setsTheFlag, call -> {
                throw SdkClientException.create("the service died here (test)");
            })) {
                follow(third, star);
                assertThat(crash.seen()).hasSize(1);
            }
            assertThat(followers(star)).as("the follow is written").isEqualTo(3);
            assertThat(account(star)).as("and the flag isn't").doesNotContainKey("celebrity");

            assertThat(follow(again ? third : somebody("fan"), star).body().get("popular").asBoolean()).isTrue();
            assertThat(account(star)).containsKey("celebrity");
        }
    }

    /** The flag is a write of its own, and another follower's transaction may hold the row just then. */
    @Test
    void theFlagGetsPastSomebodyElsesTransaction() {
        var star = somebody("star");
        follow(somebody("fan"), star);
        follow(somebody("fan"), star);
        var twice = new CountDownLatch(2);
        try (var held = Calls.before(this::setsTheFlag, call -> {
            if (twice.getCount() > 0) {
                twice.countDown();
                throw TransactionConflictException.builder().statusCode(400).message("held by another transaction (test)").build();
            }
        })) {
            assertThat(follow(somebody("fan"), star).status()).isEqualTo(200);
            assertThat(held.seen()).hasSize(3);
        }
        assertThat(account(star)).containsKey("celebrity");
    }

    private boolean setsTheFlag(Object call) {
        return call instanceof UpdateItemRequest update && update.updateExpression().contains("celebrity");
    }

    private static RuntimeException conflict() {
        return TransactionCanceledException.builder()
                .cancellationReasons(CancellationReason.builder().code("None").build(), CancellationReason.builder().code("TransactionConflict").build(),
                        CancellationReason.builder().code("None").build())
                .statusCode(400).message("conflict (test)").build();
    }

    /** All start together. */
    private static <T> List<T> atOnce(List<Callable<T>> calls) throws Exception {
        var start = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var running = calls.stream().map(call -> threads.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return call.call();
                })).toList();
                start.countDown();
                var results = new ArrayList<T>();
                for (var one : running) {
                    results.add(one.get(30, TimeUnit.SECONDS));
                }
                return results;
            } finally {
                start.countDown();
            }
        }
    }
}
