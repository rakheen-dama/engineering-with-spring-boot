package com.engineeringwithspringboot.showcase.instagram.feed.work;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Away;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Calls;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Contracts;
import com.engineeringwithspringboot.showcase.instagram.feed.support.FeedTest;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Gate;
import com.engineeringwithspringboot.showcase.instagram.feed.work.Messages.FollowChange;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.core.SdkRequest;
import software.amazon.awssdk.services.dynamodb.model.BatchWriteItemRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * Every row of the table in contracts/feeds.md, each put together with latches, and judged by the rows in {@code feed-entries}: a page would
 * repair them quietly. The handlers are called as the workers call them; the second look, two minutes later, is called by hand.
 */
class WhoCanOvertakeWhomTest extends FeedTest {

    @Autowired
    FollowChanges changes;
    @Autowired
    FanOut fanOut;

    private String ana;
    private String dan;
    private List<PostRef> dans;

    @BeforeEach
    void anaIsHereAndDanHasPosts() {
        ana = reader("ana");
        dan = somebody("dan");
        dans = List.of(post(dan, 3), post(dan, 2), post(dan, 1));
    }

    private FollowChange followed() {
        return new FollowChange(true, ana, dan, false);
    }

    private FollowChange unfollowed() {
        return new FollowChange(false, ana, dan, false);
    }

    private FollowChange secondLook() {
        return new FollowChange(false, ana, dan, true);
    }

    private boolean writesAnasEntries(SdkRequest call) {
        return call instanceof BatchWriteItemRequest write && write.requestItems().get("feed-entries").stream().anyMatch(w ->
                ana.equals((w.putRequest() == null ? w.deleteRequest().key() : w.putRequest().item()).get("user_id").s()));
    }

    private boolean deletesAnasEntries(SdkRequest call) {
        return writesAnasEntries(call) && ((BatchWriteItemRequest) call).requestItems().get("feed-entries").getFirst().deleteRequest() != null;
    }

    private static CompletableFuture<Void> meanwhile(Runnable work) {
        return CompletableFuture.runAsync(work, runnable -> Thread.ofVirtual().start(runnable));
    }

    // ── An unfollow overtakes ──

    @Test
    void anUnfollowDuringTheBackfillOfTheFollowBeforeIt() throws Exception {
        NEIGHBOURS.follow(ana, dan);
        try (var gate = new Gate(); var _ = Calls.before(this::writesAnasEntries, call -> gate.pass())) {
            var backfill = meanwhile(() -> changes.handle(followed(), false));
            gate.awaitArrival();                                        // dan's posts are read, and not stored yet
            NEIGHBOURS.unfollow(ana, dan);
            changes.handle(unfollowed(), false);                        // finds nothing to clear out
            gate.open();
            backfill.get(20, TimeUnit.SECONDS);
        }
        assertThat(stored(ana)).as("the backfill asked again and cleared out").isEmpty();
    }

    @Test
    void anUnfollowDuringAFanOut() throws Exception {
        NEIGHBOURS.follow(ana, dan);
        changes.handle(followed(), false);
        var news = post(dan, 4);
        try (var gate = new Gate(); var _ = Calls.before(call -> writesAnasEntries(call) && !deletesAnasEntries(call), call -> gate.pass())) {
            var copying = meanwhile(() -> fanOut.newPost(news));
            gate.awaitArrival();                                        // the followers are read, ana among them
            NEIGHBOURS.unfollow(ana, dan);
            changes.handle(unfollowed(), false);
            assertThat(stored(ana)).isEmpty();
            gate.open();
            copying.get(20, TimeUnit.SECONDS);
        }
        assertThat(stored(ana)).as("the known two minutes").isEqualTo(ids(news));
        long before = revision(ana);
        changes.handle(secondLook(), false);
        assertThat(stored(ana)).as("the second look").isEmpty();
        assertThat(revision(ana)).as("and the page hears of it").isEqualTo(before + 1);
    }

    @Test
    void anUnfollowWhileTheFeedIsBuilt() throws Exception {
        NEIGHBOURS.follow(ana, dan);
        isBeingBuilt(ana);
        try (var gate = new Gate(); var _ = Calls.before(call -> writesAnasEntries(call) && !deletesAnasEntries(call), call -> gate.pass())) {
            var page = CompletableFuture.supplyAsync(() -> api.get(ana, "/api/feed"));
            gate.awaitArrival();
            NEIGHBOURS.unfollow(ana, dan);
            changes.handle(unfollowed(), false);
            gate.open();
            assertThat(page.get(20, TimeUnit.SECONDS).status()).isEqualTo(200);
        }
        assertThat(stored(ana)).hasSize(3);
        changes.handle(secondLook(), false);
        assertThat(stored(ana)).isEmpty();
    }

    // ── Following again overtakes ──

    @Test
    void followingAgainWhileTheUnfollowIsClearedOut() throws Exception {
        NEIGHBOURS.follow(ana, dan);
        changes.handle(followed(), false);
        NEIGHBOURS.unfollow(ana, dan);
        try (var gate = new Gate(); var _ = Calls.before(this::deletesAnasEntries, call -> gate.pass())) {
            var clearing = meanwhile(() -> changes.handle(unfollowed(), false));
            gate.awaitArrival();                                        // it knows what to delete, and hasn't
            NEIGHBOURS.follow(ana, dan);
            changes.handle(followed(), false);                          // stores what is there anyway
            assertThat(stored(ana)).isEqualTo(ids(dans));
            gate.open();
            clearing.get(20, TimeUnit.SECONDS);
        }
        assertThat(stored(ana)).as("the clearing out asked again and filled up").isEqualTo(ids(dans));
    }

    /** As above, and then the worker can't ask again. The message comes back, they follow: "nothing to do" would leave the hole for good. */
    @Test
    void followingAgainWhileTheUnfollowIsClearedOutAndThenTheWorkerFails() throws Exception {
        NEIGHBOURS.follow(ana, dan);
        changes.handle(followed(), false);
        NEIGHBOURS.unfollow(ana, dan);
        try (var gate = new Gate(); var _ = Calls.before(this::deletesAnasEntries, call -> gate.pass())) {
            var clearing = meanwhile(() -> changes.handle(unfollowed(), false));
            gate.awaitArrival();
            NEIGHBOURS.follow(ana, dan);
            changes.handle(followed(), false);
            NEIGHBOURS.followService.refuse(503);
            gate.open();
            assertThatThrownBy(() -> clearing.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(Away.class);
        }
        assertThat(stored(ana)).as("the hole").isEmpty();
        NEIGHBOURS.followService.well();
        changes.handle(unfollowed(), true);                             // the same message, for the second time
        assertThat(stored(ana)).isEqualTo(ids(dans));
    }

    /** Its deletes are done and its worker dies. The next try finds nothing to remove, and the page must hear of it all the same. */
    @Test
    void aSecondLookThatFailedAfterItsDeletes() {
        entries.add(ana, dans);                                         // a fan-out, after the clearing out
        try (var _ = Calls.after(this::deletesAnasEntries, call -> NEIGHBOURS.followService.refuse(503))) {
            assertThatThrownBy(() -> changes.handle(secondLook(), false)).isInstanceOf(Away.class);
        }
        NEIGHBOURS.followService.well();
        assertThat(stored(ana)).isEmpty();
        assertThat(revision(ana)).isZero();
        changes.handle(secondLook(), true);
        assertThat(revision(ana)).isEqualTo(1);
    }

    @Test
    void followingAgainWithinTheTwoMinutes() {
        NEIGHBOURS.unfollow(ana, dan);
        changes.handle(unfollowed(), false);
        NEIGHBOURS.follow(ana, dan);
        changes.handle(followed(), false);
        long before = revision(ana);
        try (var writes = Calls.watch(this::writesAnasEntries)) {
            changes.handle(secondLook(), false);
            assertThat(writes.seen()).isEmpty();
        }
        assertThat(stored(ana)).isEqualTo(ids(dans));
        assertThat(revision(ana)).isEqualTo(before);
    }

    @Test
    void aPostBetweenUnfollowingAndFollowingAgain() {
        NEIGHBOURS.follow(ana, dan);
        changes.handle(followed(), false);
        NEIGHBOURS.unfollow(ana, dan);
        changes.handle(unfollowed(), false);
        var between = post(dan, 4);
        fanOut.newPost(between);
        assertThat(stored(ana)).isEmpty();
        NEIGHBOURS.follow(ana, dan);
        changes.handle(followed(), false);
        assertThat(stored(ana)).hasSize(4).startsWith(between.postId());
    }

    // ── Messages in the wrong order, and twice ──

    @Test
    void theUnfollowIsHeardBeforeTheFollowFromEarlier() {
        NEIGHBOURS.unfollow(ana, dan);                                  // how it stands, after both
        changes.handle(unfollowed(), false);
        changes.handle(followed(), false);
        assertThat(stored(ana)).isEmpty();
    }

    @Test
    void theFollowIsHeardBeforeTheUnfollowFromEarlier() {
        NEIGHBOURS.follow(ana, dan);
        changes.handle(followed(), false);
        try (var deletes = Calls.watch(this::deletesAnasEntries)) {
            changes.handle(unfollowed(), false);
            assertThat(deletes.seen()).as("not even for a moment").isEmpty();
        }
        assertThat(stored(ana)).isEqualTo(ids(dans));
    }

    @Test
    void everyMessageTwice() {
        NEIGHBOURS.follow(ana, dan);
        var news = post(dan, 4);
        for (int i = 0; i < 2; i++) {
            changes.handle(followed(), false);
            fanOut.newPost(news);
            assertThat(stored(ana)).hasSize(4);
        }
        NEIGHBOURS.unfollow(ana, dan);
        for (int i = 0; i < 2; i++) {
            changes.handle(unfollowed(), false);
            changes.handle(secondLook(), false);
            assertThat(stored(ana)).isEmpty();
        }
    }

    /** They press the button faster than we write. */
    @Test
    void afterThreeRoundsItBeginsAnew() throws Exception {
        NEIGHBOURS.follow(ana, dan);
        var questions = new AtomicInteger();
        try (var _ = NEIGHBOURS.before("GET /internal/people/" + ana + "/following/" + dan, () -> {
            questions.incrementAndGet();
            if (NEIGHBOURS.follows(ana, dan)) {
                NEIGHBOURS.unfollow(ana, dan);
            } else {
                NEIGHBOURS.follow(ana, dan);
            }
        })) {
            assertThatThrownBy(() -> changes.handle(followed(), false)).isInstanceOf(FollowChanges.StillChanging.class);
            assertThat(questions).hasValue(4);
        }
        changes.handle(unfollowed(), true);                             // whichever comes again: how it stands is what counts
        assertThat(stored(ana)).hasSize(NEIGHBOURS.follows(ana, dan) ? 3 : 0);
    }

    // ── What else the handler promises ──

    /** An author's newest 200 come without the older ones, so the feed has a hole: that is said before it is made. */
    @Test
    void theFloorIsRaisedBeforeAnythingIsStored() {
        for (int i = 4; i <= 205; i++) {
            post(dan, i);
        }
        NEIGHBOURS.follow(ana, dan);
        var floors = new CopyOnWriteArrayList<Boolean>();
        try (var _ = Calls.before(this::writesAnasEntries, call -> floors.add(readerRow(ana).containsKey("complete_from")))) {
            changes.handle(followed(), false);
        }
        assertThat(floors).hasSize(8).containsOnly(true);
        assertThat(stored(ana)).hasSize(200).endsWith(readerRow(ana).get("complete_from").s());
        assertThat(feed(ana, "?limit=50").get("source").asString()).isEqualTo("stored");

        NEIGHBOURS.unfollow(ana, dan);
        changes.handle(unfollowed(), false);
        assertThat(stored(ana)).as("all pages of them").isEmpty();
        assertThat(readerRow(ana)).as("the floor stays").containsKey("complete_from");
    }

    /** Whoever sees the new number must find the new entries. */
    @Test
    void theRevisionComesAfterTheWork() {
        NEIGHBOURS.follow(ana, dan);
        var asItWas = new CopyOnWriteArrayList<Long>();
        try (var _ = Calls.after(this::writesAnasEntries, call -> asItWas.add(revision(ana)))) {
            changes.handle(followed(), false);
            NEIGHBOURS.unfollow(ana, dan);
            changes.handle(unfollowed(), false);
        }
        assertThat(asItWas).containsExactly(0L, 1L);
        assertThat(revision(ana)).isEqualTo(2);
        changes.handle(secondLook(), false);
        assertThat(revision(ana)).as("it found nothing").isEqualTo(2);
    }

    @Test
    void onlyThisAuthorsPostsAreClearedOut() {
        var ben = somebody("ben");
        var bens = post(ben, 2);
        entries.add(ana, List.of(bens));
        entries.add(ana, dans);
        changes.handle(unfollowed(), false);
        assertThat(stored(ana)).isEqualTo(ids(bens));
    }

    @Test
    void aPopularAccountsPostsAreNotCopiedAndTheRevisionChangesAllTheSame() {
        NEIGHBOURS.popular(dan);
        NEIGHBOURS.follow(ana, dan);
        changes.handle(followed(), false);
        assertThat(stored(ana)).isEmpty();
        assertThat(revision(ana)).isEqualTo(1);
        assertThat(items(newest(ana))).isEqualTo(ids(dans));

        entries.add(ana, dans);                                         // from the time before they were popular
        NEIGHBOURS.unfollow(ana, dan);
        changes.handle(unfollowed(), false);
        assertThat(stored(ana)).isEmpty();
        assertThat(revision(ana)).isEqualTo(2);
    }

    @Test
    void forSomebodyWhoIsntHereNothingIsStored() {
        var never = somebody("never");
        NEIGHBOURS.follow(never, dan);
        changes.handle(new FollowChange(true, never, dan, false), false);
        assertThat(stored(never)).isEmpty();
        assertThat(readerRow(never)).as("no row: a feed of theirs was never built").isEmpty();
        wasHere(ana, Instant.now().minus(Duration.ofDays(31)));
        NEIGHBOURS.follow(ana, dan);
        changes.handle(followed(), false);
        assertThat(stored(ana)).isEmpty();
    }

    /** One, two minutes later, and none after that one. */
    @Test
    void theSecondLookIsSentOnce() {
        try (var sent = Calls.watch(call -> call instanceof SendMessageRequest message && message.messageBody().contains(ana))) {
            changes.handle(unfollowed(), false);
            assertThat(sent.seen()).hasSize(1);
            var message = (SendMessageRequest) sent.seen().getFirst();
            assertThat(message.delaySeconds()).isEqualTo(120);
            assertThat(message.queueUrl()).endsWith("feed-follows");
            assertThat(Contracts.message("follow-changed", message.messageBody())).isEmpty();
            assertThat(message.messageBody()).contains("\"secondLook\":true");
            changes.handle(secondLook(), false);
            NEIGHBOURS.follow(ana, dan);
            changes.handle(followed(), false);
            assertThat(sent.seen()).hasSize(1);
        }
    }

    /** A post that is made while the backfill is under way is there once. */
    @Test
    void aPostMadeMeanwhile() throws Exception {
        NEIGHBOURS.follow(ana, dan);
        var news = new PostRef[1];
        var once = new AtomicBoolean();
        try (var _ = Calls.before(this::writesAnasEntries, call -> {
            if (once.compareAndSet(false, true)) {
                news[0] = post(dan, 4);
                fanOut.newPost(news[0]);
            }
        })) {
            changes.handle(followed(), false);
        }
        assertThat(stored(ana)).hasSize(4).startsWith(news[0].postId());
    }
}
