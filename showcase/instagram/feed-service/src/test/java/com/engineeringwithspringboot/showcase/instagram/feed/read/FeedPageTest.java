package com.engineeringwithspringboot.showcase.instagram.feed.read;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Post;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Api;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Calls;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Contracts;
import com.engineeringwithspringboot.showcase.instagram.feed.support.FeedTest;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Gate;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.SdkRequest;
import software.amazon.awssdk.services.dynamodb.model.BatchWriteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import tools.jackson.databind.JsonNode;

/** contracts/feeds.md, "A page": its order, its build, and what it costs. */
class FeedPageTest extends FeedTest {

    // ── The reading order ──

    /** A follow puts a post in, and says so, just after the page has read its entries: the page must carry the old number, or it would never look again. */
    @Test
    void theRevisionIsFromBeforeTheEntries() {
        var ben = somebody("ben");
        var dan = somebody("dan");
        var ana = reader("ana", ben, dan);
        var old = List.of(post(ben, 1), post(ben, 2));
        entries.add(ana, old);
        var fromDan = post(dan, 3);
        var once = new AtomicBoolean();
        try (var _ = Calls.after(call -> readsEntriesOf(ana, call), call -> {
            if (once.compareAndSet(false, true)) {
                entries.add(ana, List.of(fromDan));
                readers.changed(ana);
            }
        })) {
            var page = feed(ana, "?limit=2");
            assertThat(items(page)).as("it doesn't have the new one").containsExactly(old.get(1).postId(), old.get(0).postId());
            assertThat(page.get("revision").asLong()).isZero();
            once.set(false);
            NEIGHBOURS.unfollow(ana, dan);
            assertThat(newest(ana).get("revision").asLong()).as("the same for newest").isEqualTo(1);
        }
        assertThat(newest(ana).get("revision").asLong()).as("so the page learns of it").isEqualTo(2);
    }

    /** A backfill raises the floor and stores an author's newest just before the page reads its entries. Below the last of them one isn't stored. */
    @Test
    void theFloorIsFromAfterTheEntries() {
        var ben = somebody("ben");
        var cleo = somebody("cleo");
        var ana = reader("ana", ben, cleo);
        var bens = post(ben, 1);
        entries.add(ana, List.of(bens));
        var notStored = post(cleo, 2);
        var lastOfTheBackfill = post(cleo, 3);
        var once = new AtomicBoolean();
        try (var _ = Calls.before(call -> readsEntriesOf(ana, call), call -> {
            if (once.compareAndSet(false, true)) {
                readers.raiseFloor(ana, lastOfTheBackfill.postId());
                entries.add(ana, List.of(lastOfTheBackfill));
            }
        })) {
            var page = feed(ana, "?limit=2");
            assertThat(page.get("source").asString()).as("not trusted").isEqualTo("built");
            assertThat(items(page)).isEqualTo(ids(lastOfTheBackfill, notStored));
        }
    }

    private static boolean readsEntriesOf(String reader, SdkRequest call) {
        return call instanceof QueryRequest query && query.tableName().equals("feed-entries")
                && query.expressionAttributeValues().get(":reader").s().equals(reader) && query.limit() != null;
    }

    // ── Building ──

    @Test
    void theFirstVisitBuildsTheFeedAndStoresIt() {
        var ben = somebody("ben");
        var cleo = somebody("cleo");
        var ana = somebody("ana");
        NEIGHBOURS.follow(ana, ben);
        NEIGHBOURS.follow(ana, cleo);
        var posts = List.of(post(cleo, 3), post(ben, 2), post(cleo, 1));
        var page = feed(ana, "?limit=2");
        assertThat(items(page)).isEqualTo(ids(posts).subList(0, 2));
        assertThat(page.get("source").asString()).isEqualTo("stored");
        assertThat(facts(page)).containsExactly("First visit in a while: 3 posts put into your feed",
                "Stored feed: 2 entries read, 0 popular accounts asked", "Cache server 2 of 3: 2 posts found, 0 from DynamoDB");
        assertThat(stored(ana)).isEqualTo(ids(posts));
        assertThat(readerRow(ana)).containsKey("last_seen").doesNotContainKeys("building", "complete_from");

        assertThat(facts(feed(ana, "?limit=2"))).as("the second visit").noneMatch(fact -> fact.startsWith("First visit"));
    }

    @Test
    void somebodyWhoWasAwayForAMonthGetsAWholeFeedAgain() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        wasHere(ana, Instant.now().minus(Duration.ofDays(30)).minusSeconds(60));
        var posts = List.of(post(ben, 2), post(ben, 1));
        assertThat(items(feed(ana, "?limit=2"))).isEqualTo(ids(posts));
        assertThat(stored(ana)).isEqualTo(ids(posts));
    }

    /**
     * From 29 days on, a day before the fan-out stops copying. With one limit for both, this page would find her just active, and the fan-out of a
     * post made this moment would find her just not.
     */
    @Test
    void aFeedIsBuiltADayBeforeTheFanOutStops() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var post = post(ben, 1);                                        // that nobody copied
        wasHere(ana, Instant.now().minus(Duration.ofDays(29)).plus(Duration.ofHours(1)));
        feed(ana, "");
        assertThat(stored(ana)).as("not yet").isEmpty();
        wasHere(ana, Instant.now().minus(Duration.ofDays(29)).minusSeconds(60));
        assertThat(readers.activeOnes(List.of(ana))).as("the fan-out still copies").containsExactly(ana);
        feed(ana, "");
        assertThat(stored(ana)).isEqualTo(ids(post));
    }

    /** The mark comes first: a post made while the feed is built is copied, because the build can't find it any more. */
    @Test
    void aPostMadeDuringTheBuildIsNotLost() throws Exception {
        var ben = somebody("ben");
        var ana = somebody("ana");
        NEIGHBOURS.follow(ana, ben);
        var before = post(ben, 1);
        try (var gate = new Gate(); var _ = NEIGHBOURS.before("POST /internal/authors/posts", gate::pass)) {
            var page = CompletableFuture.supplyAsync(() -> api.get(ana, "/api/feed?limit=1"));
            gate.awaitArrival();                                        // post-service has looked, and hasn't answered yet
            assertThat(readers.activeOnes(List.of(ana))).as("a fan-out finds her here").containsExactly(ana);
            var meanwhile = post(ben, 2);
            entries.add(meanwhile, readers.activeOnes(List.of(ana)));
            gate.open();
            assertThat(page.get(20, TimeUnit.SECONDS).status()).isEqualTo(200);
            assertThat(stored(ana)).isEqualTo(ids(meanwhile, before));
        }
    }

    /** From the mark on, new posts are copied, so a feed that wasn't built looks like one that was. */
    @Test
    void aBuildThatFailedIsDoneAgain() {
        var ben = somebody("ben");
        var ana = somebody("ana");
        NEIGHBOURS.follow(ana, ben);
        var old = List.of(post(ben, 2), post(ben, 1));
        NEIGHBOURS.postService.refuse(503, "POST /internal/authors/posts");
        var page = feed(ana, "?limit=2");
        assertThat(items(page)).isEmpty();
        assertThat(page.get("missing").asString()).isEqualTo("older-posts");
        assertThat(page.get("nextCursor").isNull()).isTrue();
        assertThat(readerRow(ana)).containsKey("building");
        NEIGHBOURS.postService.well();
        var copied = post(ben, 3);
        entries.add(copied, List.of(ana));                              // a fan-out: she is here

        assertThat(items(feed(ana, "?limit=3"))).isEqualTo(List.of(copied.postId(), old.get(0).postId(), old.get(1).postId()));
        assertThat(stored(ana)).hasSize(3);
        assertThat(readerRow(ana)).doesNotContainKey("building");
    }

    @Test
    void twoFirstVisitsAtOnceDoNoHarm() throws Exception {
        var ben = somebody("ben");
        var ana = somebody("ana");
        NEIGHBOURS.follow(ana, ben);
        var posts = List.of(post(ben, 3), post(ben, 2), post(ben, 1));
        try (var gate = new Gate(2); var _ = Calls.before(call -> call instanceof BatchWriteItemRequest write && write.toString().contains(ana), call -> gate.pass())) {
            var first = CompletableFuture.supplyAsync(() -> api.get(ana, "/api/feed?limit=3"));
            var second = CompletableFuture.supplyAsync(() -> api.get(ana, "/api/feed?limit=3"));
            gate.awaitArrival();                                        // both have found no feed, and both are about to store one
            gate.open();
            assertThat(items(first.get(20, TimeUnit.SECONDS).body())).isEqualTo(ids(posts));
            assertThat(items(second.get(20, TimeUnit.SECONDS).body())).isEqualTo(ids(posts));
        }
        assertThat(stored(ana)).isEqualTo(ids(posts));
        assertThat(readerRow(ana)).doesNotContainKey("building");
    }

    /** Only 200 are put in. Below the last of them the stored feed has a hole, and scrolling must not step over it. */
    @Test
    void scrollingPastTheEndOfWhatIsStoredShowsEveryPostOnce() {
        var ben = somebody("ben");
        var ana = somebody("ana");
        NEIGHBOURS.follow(ana, ben);
        var posts = IntStream.range(0, 230).mapToObj(i -> post(ben, i)).toList().reversed();
        var seen = new ArrayList<String>();
        var sources = new ArrayList<String>();
        for (String cursor = ""; cursor != null; ) {
            var page = feed(ana, "?limit=50" + cursor);
            seen.addAll(items(page));
            sources.add(page.get("source").asString());
            cursor = page.get("nextCursor").isNull() ? null : "&cursor=" + page.get("nextCursor").asString();
        }
        assertThat(seen).isEqualTo(ids(posts));
        assertThat(sources).containsExactly("stored", "stored", "stored", "stored", "built");
        assertThat(stored(ana)).hasSize(200);
        assertThat(readerRow(ana).get("complete_from").s()).isEqualTo(posts.get(199).postId());
    }

    /** 25 posts of one millisecond, in pages of 10; and one that comes while she scrolls. */
    @Test
    void everyPostOnceWhateverTheirTimesAndWhateverComesMeanwhile() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var posts = IntStream.range(0, 25).mapToObj(i -> post(ben, 1)).toList();
        entries.add(ana, posts);
        var first = feed(ana, "?limit=10");
        entries.add(ana, List.of(post(ben, 2)));
        var second = feed(ana, "?limit=10&cursor=" + first.get("nextCursor").asString());
        var third = feed(ana, "?limit=10&cursor=" + second.get("nextCursor").asString());
        var seen = new ArrayList<>(items(first));
        seen.addAll(items(second));
        seen.addAll(items(third));
        assertThat(seen).hasSize(25).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(ids(posts));
        assertThat(third.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void expiredEntriesAreNotTrusted() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var day = 24 * 3600;
        var recent = post(ben, 1);
        var old = post(ben, -31 * day);
        var older = post(ben, -32 * day);
        entries.add(ana, List.of(recent, older));                       // the TTL took one, and not yet the other
        var page = feed(ana, "?limit=2");
        assertThat(items(page)).isEqualTo(ids(recent, old));
        assertThat(page.get("source").asString()).isEqualTo("built");
    }

    // ── The rest ──

    @Test
    void aVisitIsWrittenOnceADayAtMost() {
        var ana = reader("ana");
        var hoursAgo = Instant.now().minus(Duration.ofHours(23));
        wasHere(ana, hoursAgo);
        feed(ana, "");
        assertThat(readerRow(ana).get("last_seen").n()).isEqualTo(Long.toString(hoursAgo.toEpochMilli()));
        wasHere(ana, hoursAgo.minus(Duration.ofHours(2)));
        feed(ana, "");
        assertThat(Long.parseLong(readerRow(ana).get("last_seen").n())).isGreaterThan(hoursAgo.toEpochMilli());
    }

    @Test
    void newestBuildsNothingAsksForNoTextAndMarksNoVisit() {
        var ben = somebody("ben");
        var ana = somebody("ana");
        NEIGHBOURS.follow(ana, ben);
        post(ben, 1);
        int batches = NEIGHBOURS.asked("POST /internal/.*").size();
        assertThat(items(newest(ana))).isEmpty();
        assertThat(readerRow(ana)).isEmpty();

        var bea = reader("bea", ben);
        var posts = IntStream.range(0, 21).mapToObj(i -> post(ben, i)).toList();
        entries.add(bea, posts);
        assertThat(items(newest(bea))).isEqualTo(ids(posts.reversed().subList(0, 20)));
        assertThat(NEIGHBOURS.asked("POST /internal/.*")).hasSize(batches);
    }

    /** Every follower's page asks for the same: the newest of a popular account, kept for 3 s. And whom a reader follows is kept as long as the revision is the same. */
    @Test
    void popularAccountsAreAskedOnceForManyReaders() {
        var star = somebody("star");
        NEIGHBOURS.popular(star);
        var posts = List.of(post(star, 2), post(star, 1));
        var fans = IntStream.range(0, 10).mapToObj(i -> reader("fan", star)).toList();
        for (var fan : fans) {
            assertThat(items(newest(fan))).isEqualTo(ids(posts));
            assertThat(items(newest(fan))).isEqualTo(ids(posts));
            assertThat(NEIGHBOURS.asked("GET /internal/people/" + fan + "/popular-following")).hasSizeLessThanOrEqualTo(1);
            assertThat(stored(fan)).as("copied to nobody").isEmpty();
        }
        assertThat(NEIGHBOURS.asked("GET /internal/authors/" + star + "/posts.*")).hasSizeLessThanOrEqualTo(3);

        var idol = somebody("idol");
        NEIGHBOURS.popular(idol);
        var news = post(idol, 3);
        NEIGHBOURS.follow(fans.getLast(), idol);
        readers.changed(fans.getLast());
        assertThat(items(newest(fans.getLast()))).as("another revision, another question").startsWith(news.postId());
        assertThat(facts(feed(fans.getLast(), "?limit=3"))).contains("Stored feed: 0 entries read, 2 popular accounts asked");
    }

    /** A page is a handful of requests, however many accounts the reader follows. */
    @Test
    void aStoredPageCostsTheSameForWhoeverFollowsAThousand() {
        var ana = reader("ana");
        var authors = IntStream.range(0, 1_000).mapToObj(i -> "author-" + ana + "-" + i).toList();
        authors.forEach(author -> NEIGHBOURS.follow(ana, author));
        entries.add(ana, authors.subList(0, 30).stream().map(author -> post(author, 1)).toList());
        int asked = NEIGHBOURS.asked(".*").size();
        try (var calls = Calls.watch(call -> true)) {
            assertThat(feed(ana, "").get("source").asString()).isEqualTo("stored");
            assertThat(calls.seen().stream().filter(call -> call.toString().contains(ana))).as("requests to DynamoDB").hasSize(3);
        }
        assertThat(NEIGHBOURS.asked(".*")).as("whom of the popular, and the posts").hasSize(asked + 2);
    }

    /**
     * 2,500 people with ids as long as they may be: three pages of follows, and three questions of up to 1,000 ids to post-service, each within
     * the 40 KB it takes. Somebody from each of them has posted.
     */
    @Test
    void aFeedBuiltFromMoreThanAThousandAccountsLeavesNobodyOut() {
        var ana = somebody("ana");
        var authors = IntStream.range(0, 2_500).mapToObj(i -> "author-of-%s-".formatted(ana) + "%04d".formatted(i))
                .map(id -> id + "x".repeat(32 - id.length())).toList();
        authors.forEach(author -> NEIGHBOURS.follow(ana, author));
        var posts = IntStream.of(0, 999, 1_000, 1_999, 2_000, 2_499).mapToObj(i -> post(authors.get(i), i)).toList().reversed();
        var page = feed(ana, "");
        assertThat(items(page)).isEqualTo(ids(posts));
        assertThat(page.get("partial").asBoolean()).isFalse();
        assertThat(facts(page)).contains("Built on the spot from 2500 accounts: the stored feed ended here");
        assertThat(stored(ana)).isEqualTo(ids(posts));
    }

    /** One of the questions isn't answered: then the page says that something is missing. */
    @Test
    void ifSomeOfThoseCantBeAskedThePageSaysSo() throws Exception {
        var ana = reader("ana");
        IntStream.range(0, 1_001).forEach(i -> NEIGHBOURS.follow(ana, "author-of-%s-%04d".formatted(ana, i)));
        post("author-of-%s-0000".formatted(ana), 1);
        post("author-of-%s-1000".formatted(ana), 2);
        try (var _ = NEIGHBOURS.before("POST /internal/authors/posts", () -> NEIGHBOURS.postService.refuse(503, "POST /internal/authors/posts"))) {
            var page = feed(ana, "");                                   // the first is answered, the second isn't
            assertThat(page.get("partial").asBoolean()).isTrue();
            assertThat(page.get("missing").asString()).isEqualTo("older-posts");
            assertThat(items(page)).isEmpty();
        }
    }

    @Test
    void aPostThatIsntThereIsLeftOutAndIsNotTheEnd() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        PostRef first = post(ben, 3), gone = post(ben, 2), last = post(ben, 1);
        entries.add(ana, List.of(first, gone, last));
        NEIGHBOURS.forget(gone);
        var page = feed(ana, "?limit=2");
        assertThat(items(page)).isEqualTo(ids(first));
        assertThat(page.get("nextCursor").asString()).isEqualTo(gone.postId());
    }

    @Test
    void copies() {
        var nobodys = post(somebody("ben"), 1).postId();
        var none = api.get("ana", "/api/posts/" + nobodys + "/copies");
        assertThat(Contracts.answer("public-api", "copies", none.body())).isEmpty();
        assertThat(none.body().get("parts").asInt()).isZero();
        assertThat(none.body().get("facts")).isEmpty();
        isProblem(api.get("ana", "/api/posts/not-an-id/copies"), 400, "invalid-request");
        isProblem(api.get("ana", "/api/posts/" + nobodys.toUpperCase() + "/copies"), 400, "invalid-request");
    }

    @Test
    void whatIsAskedIsChecked() {
        isProblem(api.get("ana", "/api/feed?limit=0"), 400, "invalid-request");
        isProblem(api.get("ana", "/api/feed?limit=51"), 400, "invalid-request");
        isProblem(api.get("ana", "/api/feed?limit=many"), 400, "invalid-request");
        isProblem(api.get("ana", "/api/feed?cursor=yesterday"), 400, "invalid-request");
        isProblem(api.get(null, "/api/feed"), 400, "invalid-request");
        isProblem(api.get("Not An Id", "/api/feed/newest"), 400, "invalid-request");
    }

    /** Posts are passed on as they came: both kinds, every field. */
    @Test
    void aPostLosesNothingOnItsWay() {
        for (JsonNode post : Contracts.json("examples/feed.json").get("items")) {
            assertThat(Api.JSON.<JsonNode>valueToTree(Api.JSON.treeToValue(post, Post.class))).isEqualTo(post);
        }
    }

    private static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
    }
}
