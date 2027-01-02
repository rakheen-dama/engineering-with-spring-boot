package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static com.engineeringwithspringboot.showcase.instagram.post.support.Person.file;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Person.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.post.PostProperties;
import com.engineeringwithspringboot.showcase.instagram.post.posts.Kind;
import com.engineeringwithspringboot.showcase.instagram.post.support.Api;
import com.engineeringwithspringboot.showcase.instagram.post.support.Contract;
import com.engineeringwithspringboot.showcase.instagram.post.support.Dynamo;
import com.engineeringwithspringboot.showcase.instagram.post.support.Person;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import com.engineeringwithspringboot.showcase.instagram.post.support.Seen;
import com.engineeringwithspringboot.showcase.instagram.post.support.StorageServer;
import com.engineeringwithspringboot.showcase.instagram.post.support.Together;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HashSet;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;

/** Gap 1: one press of Post is one draft, however often it is sent. */
class AnnouncingTest extends PostTest {

    private static final long MB = 1024 * 1024;

    @Autowired
    private DraftTable drafts;
    @Autowired
    private Storage storage;
    @Autowired
    private PostProperties properties;

    @Test
    void theSameRequestAgainIsTheSameDraft() {
        var key = newKey();
        var first = ben.announce(key, file("photo", "First light", 1000));
        assertThat(first.status()).isEqualTo(201);
        Contract.fits("post", "/api/drafts", first);
        assertThat(first.text("status")).isEqualTo("uploading");

        var again = ben.announce(key, file("photo", "  First light ", 1000));
        assertThat(again.status()).isEqualTo(200);
        Contract.fits("post", "/api/drafts", again);
        assertThat(again.text("id")).isEqualTo(first.text("id"));
        assertThat(again.body().at("/facts/0/key").asString()).isEqualTo("same-request");
        assertThat(draftsOf()).isEqualTo(1);
        assertThat(StorageServer.openUploads(first.text("id"))).isEqualTo(1);
    }

    @Test
    void tenEqualRequestsAtOnceAreOneDraft() {
        var key = newKey();
        var answers = Together.run(10, i -> ben.announce(key, file("video", "Ferry", 7 * MB)));
        assertThat(answers).extracting(Api.Reply::status).containsOnly(200, 201);
        assertThat(answers).filteredOn(answer -> answer.status() == 201).hasSize(1);
        assertThat(new HashSet<>(answers.stream().map(answer -> answer.text("id")).toList())).hasSize(1);
        assertThat(draftsOf()).isEqualTo(1);
        assertThat(StorageServer.openUploads(answers.getFirst().text("id"))).isEqualTo(1);
    }

    /** Whoever announced it died before storage had opened the upload. Two try again at once. */
    @Test
    void aRequestThatDiedIsTakenOver() {
        var key = newKey();
        var id = DraftId.of(ben.id(), key);
        assertThat(drafts.announce(id, ben.id(), Kind.PHOTO, "First light", 1000, Person.FINGERPRINT)).isTrue();
        isProblem(ben.get(id), 404, "not-found");

        var answers = Together.run(2, i -> ben.announce(key, file("photo", "First light", 1000)));
        assertThat(answers).extracting(Api.Reply::status).containsExactlyInAnyOrder(200, 201);
        assertThat(answers).extracting(answer -> answer.text("id")).containsOnly(id);
        assertThat(StorageServer.openUploads(id)).as("the other one's upload was aborted").isEqualTo(1);
        assertThat(ben.send(id, 1, 1000)).isNotEmpty();
    }

    /** DynamoDB did it, its answer was late, and the client asked again by itself: "no" then means "you have". */
    @Test
    void itsOwnMoveIsNotTakenForSomebodyElses() {
        var deaf = Seen.client(DynamoDbClient.class, dynamoDb, (method, arguments, real) -> {
            var answer = real.go();
            if (method.equals("updateItem")) {
                throw ConditionalCheckFailedException.builder().statusCode(400).build();
            }
            return answer;
        });
        var key = newKey();
        var announced = new Uploads(new DraftTable(deaf, InstantSource.system()), storage, properties)
                .announce(ben.id(), key, new Uploads.File(Kind.PHOTO, "x", 1000, Person.FINGERPRINT));
        assertThat(announced.isNew()).isTrue();
        assertThat(StorageServer.openUploads(announced.draft().id())).as("it isn't aborted").isEqualTo(1);
        assertThat(ben.send(announced.draft().id(), 1, 1000)).isNotEmpty();
    }

    @Test
    void theSameKeyForSomethingElseIsRefused() {
        var key = newKey();
        ben.announce(key, file("photo", "First light", 1000));
        isInvalid(ben.announce(key, file("photo", "First light", 1001)), "Idempotency-Key");
        isInvalid(ben.announce(key, file("photo", "Second light", 1000)), "Idempotency-Key");
        isInvalid(ben.announce(key, file("video", "First light", 1000)), "Idempotency-Key");
        isInvalid(ben.announce(key, file("photo", "First light", 1000).replace("0123", "3210")), "Idempotency-Key");
        var ana = somebody();
        assertThat(ana.announce(key, file("photo", "Mine", 5)).status()).as("another person's key is another key").isEqualTo(201);
    }

    @Test
    void theIdIsTheContracts() {
        for (var c : Contract.vectors("draft-ids")) {
            assertThat(DraftId.of(c.required("person").asString(), c.required("key").asString())).isEqualTo(c.required("draftId").asString());
        }
    }

    @Test
    void itIsCheckedFirst() {
        isInvalid(ben.announce(null, file("photo", "x", 1)), "Idempotency-Key");
        isInvalid(ben.announce("too-short", file("photo", "x", 1)), "Idempotency-Key");
        isInvalid(ben.announce(newKey(), file("poem", "x", 1)), "kind");
        isInvalid(ben.announce(newKey(), file("photo", "x", 0)), "sizeBytes");
        isInvalid(ben.announce(newKey(), file("photo", "x".repeat(2001), 1)), "caption");
        isInvalid(ben.announce(newKey(), file("photo", "half \\ud83d a character", 1)), "caption");
        isInvalid(ben.announce(newKey(), file("photo", "x", 1).replace("\"kind\"", "\"owner\":\"ana\",\"kind\"")), "owner");
        isInvalid(ben.announce(newKey(), "{\"kind\":\"photo\",\"caption\":\"x\",\"sizeBytes\":1}"), "fingerprint");
        var tooLarge = ben.announce(newKey(), file("photo", "x", 8 * MB + 1));
        isInvalid(tooLarge, "sizeBytes");
        assertThat(tooLarge.body().at("/errors/0/message").asString()).isEqualTo("at most 8 MB");
        assertThat(ben.announce(newKey(), file("video", "x", 200 * MB + 1)).body().at("/errors/0/message").asString()).isEqualTo("at most 200 MB");
        assertThat(draftsOf()).isZero();
        assertThat(ben.announce(newKey(), file("photo", "x", 8 * MB)).status()).isEqualTo(201);
        assertThat(ben.announce(newKey(), file("video", "\ud83c\udf0a".repeat(2000), 200 * MB)).status()).as("2,000 characters, however long")
                .isEqualTo(201);
    }

    @Test
    void tenAtATime() {
        var key = newKey();
        var first = ben.announce(key, file("photo", "x", 1)).text("id");
        for (int i = 1; i < 10; i++) {
            ben.draft("photo", 1);
        }
        isProblem(ben.announce(newKey(), file("photo", "x", 1)), 409, "too-many-drafts");
        assertThat(ben.announce(key, file("photo", "x", 1)).status()).as("one that is there already").isEqualTo(200);
        assertThat(ben.discard(first).status()).isEqualTo(204);
        assertThat(ben.announce(newKey(), file("photo", "x", 1)).status()).isEqualTo(201);
    }

    /** Whoever is told to finish or discard one first has to see them, however much came after them. */
    @ParameterizedTest
    @EnumSource(names = {"POSTED", "REFUSED"})
    void theTenAreAlwaysInTheList(Status later) {
        var ten = IntStream.range(0, 10).mapToObj(i -> ben.draft("photo", 1)).toList();
        for (int i = 0; i < 130; i++) {
            closed(later);
        }
        var listed = api.get(ben.id(), "/api/drafts");
        Contract.fits("get", "/api/drafts", listed);
        var ids = listed.body().required("items").valueStream().map(item -> item.required("id").asString()).toList();
        assertThat(ids).as("newest first, each once").containsSubsequence(ten.reversed()).doesNotHaveDuplicates()
                .hasSize(50 + 10);

        isProblem(ben.announce(newKey(), file("photo", "x", 1)), 409, "too-many-drafts");
        assertThat(ten).allSatisfy(id -> assertThat(ben.discard(id).status()).isEqualTo(204));
        assertThat(api.get(ben.id(), "/api/drafts").body().required("items").valueStream().map(item -> item.required("status").asString()))
                .doesNotContain("uploading");
        assertThat(ben.announce(newKey(), file("photo", "x", 1)).status()).isEqualTo(201);
    }

    @Test
    void theNewestFiftyAreFoundHoweverManyWereDiscardedSince() {
        var refused = IntStream.range(0, 53).mapToObj(i -> closed(Status.REFUSED)).toList();
        for (int i = 0; i < 130; i++) {
            closed(Status.DISCARDED);
        }
        var listed = api.get(ben.id(), "/api/drafts").body().required("items");
        assertThat(listed.valueStream().map(item -> item.required("id").asString())).containsExactlyElementsOf(refused.subList(3, 53).reversed());
    }

    /** What was refused is kept for a month, and the upload before it may have taken another. */
    @Test
    void afterAMonthAwayTheListIsStillThere() {
        for (int i = 0; i < 101; i++) {
            closed(Status.REFUSED);
        }
        var now = Instant.now();
        var inAMonth = new DraftTable(dynamoDb, InstantSource.fixed(now.plus(Duration.ofDays(31))));
        assertThat(inAMonth.shown(ben.id(), now)).hasSize(101);
    }

    /** A draft of Ben's that has been through everything. Its id. */
    private String closed(Status as) {
        var id = DraftId.of(ben.id(), newKey());
        drafts.announce(id, ben.id(), Kind.PHOTO, "x", 1, Person.FINGERPRINT);
        drafts.opened(id, "none");
        if (as == Status.DISCARDED) {
            drafts.discard(id);
            return id;
        }
        drafts.finishing(id);
        drafts.start(id, "run");
        if (as == Status.REFUSED) {
            drafts.refuse(id, "damaged", "x");
        } else {
            dynamoDb.transactWriteItems(b -> b.transactItems(List.of(TransactWriteItem.builder().update(drafts.posted(id, "none")).build())));
        }
        return id;
    }

    /** Gap 6 for storage: 503 within 8 s and not a 500, nothing is shown, and the same key goes on. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void storageIsAway(boolean standsStill) {
        var key = newKey();
        Runnable test = () -> {
            var began = System.nanoTime();
            isProblem(ben.announce(key, file("photo", "x", 1000)), 503, "storage-unavailable");
            assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(8));
            assertThat(api.get(ben.id(), "/api/drafts").body().required("items")).isEmpty();
        };
        if (standsStill) {
            StorageServer.whilePaused(test);
        } else {
            StorageServer.whileGone(test);
        }
        var answer = ben.announce(key, file("photo", "x", 1000));
        assertThat(answer.status()).isEqualTo(201);
        assertThat(ben.send(answer.text("id"), 1, 1000)).isNotEmpty();
    }

    private long draftsOf() {
        return Dynamo.rows(dynamoDb, "drafts").stream().filter(row -> row.get("owner_id").s().equals(ben.id())).count();
    }
}
