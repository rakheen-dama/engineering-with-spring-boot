package com.engineeringwithspringboot.showcase.instagram.feed.work;

import static org.assertj.core.api.Assertions.assertThat;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromN;
import static software.amazon.awssdk.services.dynamodb.model.AttributeValue.fromS;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Calls;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Contracts;
import com.engineeringwithspringboot.showcase.instagram.feed.support.FeedTest;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Gate;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Parallel;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.core.SdkRequest;
import software.amazon.awssdk.services.dynamodb.model.BatchWriteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.WriteRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import tools.jackson.databind.JsonNode;

/** contracts/feeds.md, "A new post". */
class FanOutTest extends FeedTest {

    @Autowired
    FanOut fanOut;

    private JsonNode copies(PostRef post) {
        var reply = api.get("ana", "/api/posts/" + post.postId() + "/copies");
        assertThat(Contracts.answer("public-api", "copies", reply.body())).isEmpty();
        return reply.body();
    }

    /** As many people who were here just now and follow this author. */
    private List<String> audience(String author, int size) {
        var fans = IntStream.range(0, size).mapToObj(i -> "fan-of-" + author + "-" + i).toList();
        fans.forEach(fan -> NEIGHBOURS.follow(fan, author));
        var now = Long.toString(Instant.now().toEpochMilli());
        Parallel.map(IntStream.range(0, (size + 24) / 25).boxed().toList(), 8, n -> dynamoDb.batchWriteItem(b -> b.requestItems(Map.of("readers",
                fans.subList(n * 25, Math.min(size, n * 25 + 25)).stream().map(fan -> WriteRequest.builder()
                        .putRequest(p -> p.item(Map.of("user_id", fromS(fan), "last_seen", fromN(now)))).build()).toList()))));
        return fans;
    }

    private static boolean copies(SdkRequest call, PostRef post) {
        return call instanceof BatchWriteItemRequest write && write.requestItems().containsKey("feed-entries")
                && write.requestItems().get("feed-entries").getFirst().putRequest() != null
                && write.requestItems().get("feed-entries").getFirst().putRequest().item().get("post_id").s().equals(post.postId());
    }

    @Test
    void onlyThoseWhoAreHereGetACopyAndTwiceIsOnce() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var cleo = reader("cleo", ben);
        var away = reader("away", ben);
        wasHere(away, Instant.now().minusSeconds(31 * 24 * 3600));
        var never = somebody("never");
        NEIGHBOURS.follow(never, ben);
        var stranger = reader("stranger");
        var post = post(ben, 1);
        for (int i = 0; i < 2; i++) {
            fanOut.newPost(post);
            assertThat(stored(ana)).isEqualTo(ids(post));
            assertThat(stored(cleo)).isEqualTo(ids(post));
            assertThat(List.of(stored(away), stored(never), stored(stranger), stored(ben))).allMatch(List::isEmpty);
            var copies = copies(post);
            assertThat(copies.get("copies").asInt()).isEqualTo(2);
            assertThat(copies.get("parts").asInt()).isEqualTo(1);
            assertThat(copies.get("popular").asBoolean()).isFalse();
            assertThat(facts(copies)).containsExactly("Copied to 2 feeds");
        }
        var entry = dynamoDb.getItem(b -> b.tableName("feed-entries").key(Map.of("user_id", fromS(ana), "post_id", fromS(post.postId())))).item();
        assertThat(entry.get("author_id").s()).isEqualTo(ben);
        assertThat(Long.parseLong(entry.get("expires_at").n())).isEqualTo(base.plusSeconds(1).getEpochSecond() + 30 * 24 * 3600);
    }

    /** One entry is written, however long the feed is; and one that comes late is put in its place. */
    @Test
    void whatACopyCosts() {
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        entries.add(ana, IntStream.range(0, 200).mapToObj(i -> post(ben, 10 + i)).toList());
        var late = post(ben, 1);
        try (var writes = Calls.watch(call -> copies(call, late))) {
            fanOut.newPost(late);
            assertThat(writes.seen()).hasSize(1).allSatisfy(write ->
                    assertThat(((BatchWriteItemRequest) write).requestItems().get("feed-entries")).hasSize(1));
        }
        assertThat(stored(ana)).hasSize(201).endsWith(late.postId());
    }

    /** Those who followed before have what was copied, and find the rest on the account. */
    @Test
    void nobodyMissesAnythingWhenAnAccountBecomesPopular() {
        var star = somebody("star");
        var early = reader("early", star);
        var copied = post(star, 1);
        fanOut.newPost(copied);
        assertThat(items(feed(early, "?limit=1"))).isEqualTo(ids(copied));
        NEIGHBOURS.popular(star);
        var fetched = post(star, 2);
        fanOut.newPost(fetched);
        assertThat(stored(early)).isEqualTo(ids(copied));
        eventually("both, once what was kept has run out", () -> items(newest(early)), ids(fetched, copied));
    }

    @Test
    void aPopularAccountsPostIsCopiedToNobody() {
        var star = somebody("star");
        NEIGHBOURS.popular(star);
        var ana = reader("ana", star);
        var post = post(star, 1);
        fanOut.newPost(post);
        assertThat(stored(ana)).isEmpty();
        assertThat(copies(post).get("popular").asBoolean()).isTrue();
        assertThat(copies(post).get("parts").asInt()).isEqualTo(1);
        assertThat(facts(copies(post))).containsExactly("Popular account: copied to nobody, fetched on reading");
        assertThat(items(feed(ana, ""))).isEqualTo(ids(post));
    }

    @Test
    void anAuthorNobodyKnows() {
        var post = post("nobody-knows-me", 1);
        fanOut.newPost(post);
        assertThat(copies(post).get("parts").asInt()).isZero();
    }

    /** Through the queues. 1,100 followers are three chunks, each a message. One of them fails half way, and only that one is done again. */
    @Test
    void aLargeFanOutInChunksAndAFailureRepeatsAtMostOne() {
        var ben = somebody("ben");
        var fans = audience(ben, 1_100);
        var post = post(ben, 1);
        var written = new AtomicInteger();
        var batches = new AtomicInteger();
        try (var chunks = Calls.watch(call -> call instanceof SendMessageRequest m && m.messageBody().contains(post.postId()) && m.queueUrl().endsWith("feed-fanout-chunks"));
             var _ = Calls.before(call -> copies(call, post), call -> {
                 if (batches.incrementAndGet() == 30) {
                     throw new IllegalStateException("the worker died here (test)");
                 }
                 written.addAndGet(((BatchWriteItemRequest) call).requestItems().get("feed-entries").size());
             })) {
            send("feed-fanout", postCreated(post));
            eventually("copied", () -> copies(post).get("parts").asInt(), 3);
            assertThat(chunks.seen()).hasSize(3).allSatisfy(chunk ->
                    assertThat(Contracts.message("fanout-chunk", ((SendMessageRequest) chunk).messageBody())).isEmpty());
        }
        assertThat(copies(post).get("copies").asInt()).isEqualTo(1_100);
        assertThat(Parallel.map(fans, 16, this::stored)).allMatch(rows -> rows.equals(ids(post)));
        assertThat(written.get()).as("entries written").isBetween(1_100, 1_100 + 500);
    }

    /** Exactly one chunk's worth: nothing is dealt out. */
    @Test
    void fiveHundredFollowersAreNoChunks() {
        var ben = somebody("ben");
        audience(ben, 500);
        var post = post(ben, 1);
        try (var sent = Calls.watch(call -> call instanceof SendMessageRequest m && m.messageBody().contains(post.postId()))) {
            fanOut.newPost(post);
            assertThat(sent.seen()).isEmpty();
        }
        assertThat(copies(post).get("copies").asInt()).isEqualTo(500);
    }

    @Test
    void aSmallAuthorsPostDoesntWaitForALargeOnes() throws Exception {
        var idol = somebody("idol");
        audience(idol, 1_100);
        var ben = somebody("ben");
        var ana = reader("ana", ben);
        var toMany = post(idol, 1);
        var toAna = post(ben, 2);
        try (var gate = new Gate(); var _ = Calls.before(call -> copies(call, toMany), call -> gate.pass())) {
            send("feed-fanout", postCreated(toMany));
            gate.awaitArrival();                                        // workers are in the middle of the large one
            send("feed-fanout", postCreated(toAna));
            eventually("ana has hers", () -> stored(ana), ids(toAna));
        }
    }
}
