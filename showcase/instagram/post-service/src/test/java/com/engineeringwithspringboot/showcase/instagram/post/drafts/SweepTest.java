package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.post.posts.Kind;
import com.engineeringwithspringboot.showcase.instagram.post.support.Person;
import com.engineeringwithspringboot.showcase.instagram.post.support.StorageServer;
import com.engineeringwithspringboot.showcase.instagram.post.support.Together;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** What nobody goes on with by themselves (contracts/drafts.md, "The sweep"). */
class SweepTest extends LaterTest {

    @AfterEach
    void storageIsWell() {
        STORAGE.fail(draft -> false);
        STORAGE.hideWhatIsMissing(false);
        STORAGE.letGo();
    }

    /** Real S3 answers 403 to a HEAD for a file that isn't there: that is no outage. */
    @Test
    void storageThatHidesWhatIsMissing() {
        STORAGE.hideWhatIsMissing(true);
        var whole = finishing(ben.sent());
        var empty = ben.sent();
        storage.abort(empty, row(empty).get("upload_id").s());
        drafts.finishing(empty);
        later(Duration.ofSeconds(11));
        assertThat(status(whole)).isEqualTo("uploaded");
        assertThat(status(empty)).isEqualTo("finishing");
        later(Duration.ofSeconds(51));
        assertThat(ben.get(empty).body().at("/refusal/reason").asString()).isEqualTo("gave-up");
    }

    /** A dozen that storage says nothing good about, whatever is asked, and three that are well. */
    @Test
    void troubleWithSomeIsNotTheOthers() {
        var inTrouble = new HashSet<String>();
        var well = new ArrayList<String>();
        for (int i = 0; i < 15; i++) {
            (i % 5 == 4 ? well : inTrouble).add(finishing(ben.sent()));
        }
        STORAGE.fail(403, inTrouble::contains);
        later(Duration.ofSeconds(61));
        assertThat(well).allSatisfy(draft -> assertThat(status(draft)).isEqualTo("uploaded"));
        assertThat(inTrouble).as("forbidden is away, not gone").allSatisfy(draft -> assertThat(status(draft)).isEqualTo("finishing"));
        STORAGE.fail(draft -> false);
        sweep.sweep();
        assertThat(inTrouble).allSatisfy(draft -> assertThat(status(draft)).isEqualTo("uploaded"));
    }

    /** A part was replaced by a shorter one just when storage was told. */
    @Test
    void givenUpWithSomeOfItsPartsNothingStaysBehind() {
        var draft = ben.draft("video", Person.PART + 1000L);
        ben.send(draft, 1, Person.PART);
        finishing(draft);
        later(Duration.ofSeconds(50));
        assertThat(status(draft)).isEqualTo("finishing");
        assertThat(StorageServer.openUploads(draft)).isEqualTo(1);
        later(Duration.ofSeconds(11));
        assertThat(ben.get(draft).body().at("/refusal/reason").asString()).isEqualTo("gave-up");
        assertThat(StorageServer.openUploads(draft)).isZero();
    }

    /** Two instances, and both are told to put the same file together at the same moment. */
    @Test
    void twoSweepsAtOnce() {
        var other = new Sweep(drafts, storage, clock, tables);
        var whole = new ArrayList<String>();
        var gone = new ArrayList<String>();
        var opening = new ArrayList<String>();
        for (int i = 0; i < 4; i++) {
            whole.add(finishing(ben.sent()));
            var empty = ben.sent();
            storage.abort(empty, row(empty).get("upload_id").s());
            gone.add(finishing(empty));
            opening.add(DraftId.of(ben.id(), Person.newKey()));
            drafts.announce(opening.getLast(), ben.id(), Kind.PHOTO, "", 1, Person.FINGERPRINT);
        }
        var discarded = ben.sent();
        ben.discard(discarded);
        STORAGE.hold("uploadId=");
        clock.move(Duration.ofSeconds(61));
        var both = Together.start(2, i -> {
            (i == 0 ? sweep : other).sweep();
            return i;
        });
        await().atMost(Duration.ofSeconds(20)).until(() -> STORAGE.held() >= 2);
        STORAGE.letGo();
        Together.results(both);

        assertThat(whole).allSatisfy(draft -> {
            assertThat(status(draft)).isEqualTo("uploaded");
            assertThat(StorageServer.fileSize(draft)).isEqualTo(1000);
            assertThat(row(draft).get("version").n()).as("opened, finishing, uploaded: each once").isEqualTo("4");
        });
        assertThat(gone).allSatisfy(draft -> {
            assertThat(status(draft)).isEqualTo("refused");
            assertThat(row(draft).get("version").n()).isEqualTo("4");
        });
        assertThat(opening).allSatisfy(draft -> assertThat(status(draft)).isEqualTo("gone"));
        assertThat(row(discarded)).doesNotContainKey("open_status");
        assertThat(StorageServer.openUploads(discarded)).isZero();
    }

    private String finishing(String draft) {
        assertThat(drafts.finishing(draft)).isPresent();
        return draft;
    }

    @Test
    void oneThatStorageNeverOpenedGoesAfterAMinute() {
        var id = DraftId.of(ben.id(), Person.newKey());
        drafts.announce(id, ben.id(), Kind.PHOTO, "", 1, Person.FINGERPRINT);
        var opened = ben.draft("photo", 1);
        later(Duration.ofSeconds(50));
        assertThat(status(id)).isEqualTo("opening");
        later(Duration.ofSeconds(11));
        assertThat(status(id)).isEqualTo("gone");
        assertThat(status(opened)).isEqualTo("uploading");
    }

    @Test
    void oneWithoutASignOfLifeForADayIsDiscardedAndItsPartsGo() {
        var quiet = ben.sent();
        var busy = ben.sent();
        later(Duration.ofHours(23));
        ben.addresses(busy, Person.FINGERPRINT, 1);
        later(Duration.ofMinutes(61));
        assertThat(status(quiet)).isEqualTo("discarded");
        assertThat(status(busy)).isEqualTo("uploading");
        isProblem(ben.get(quiet), 404, "not-found");
        sweep.sweep();
        assertThat(StorageServer.openUploads(quiet)).isZero();
        assertThat(row(quiet)).doesNotContainKey("open_status").containsKey("expires_at");
    }

    /** Nobody looks back further than that, in the list or when uploads are counted: one that lived on would be hidden. */
    @Test
    void oneAnnouncedOverAMonthAgoIsAbandonedWhateverItsSignsOfLife() {
        var old = ben.sent();
        for (int day = 0; day < 31; day++) {
            assertThat(ben.addresses(old, Person.FINGERPRINT, 1).status()).as("day %d", day).isEqualTo(200);
            later(Duration.ofHours(23));
        }
        assertThat(ben.addresses(old, Person.FINGERPRINT, 1).status()).as("29.7 days").isEqualTo(200);
        later(Duration.ofHours(8));
        assertThat(status(old)).isEqualTo("uploading");
        assertThat(api.get(ben.id(), "/api/drafts").body().at("/items/0/id").asString()).as("not hidden as long as it lives").isEqualTo(old);
        isProblem(ben.addresses(old, Person.FINGERPRINT, 1), 404, "not-found");
        assertThat(status(old)).isEqualTo("discarded");
        assertThat(api.get(ben.id(), "/api/drafts").body().required("items")).isEmpty();
        sweep.sweep();
        assertThat(StorageServer.openUploads(old)).isZero();

        var reported = ben.sent();
        var resumed = ben.sent();
        clock.move(Duration.ofDays(30).plusMinutes(1));
        isProblem(ben.report(reported, 1, "x"), 404, "not-found");
        isProblem(ben.upload(resumed), 404, "not-found");
        assertThat(List.of(status(reported), status(resumed))).containsOnly("discarded");
    }

    @Test
    void withNeitherFileNorPartsItIsGivenUpAfterAMinute() {
        var draft = ben.sent();
        storage.abort(draft, row(draft).get("upload_id").s());
        drafts.finishing(draft);
        later(Duration.ofSeconds(50));
        assertThat(status(draft)).isEqualTo("finishing");
        later(Duration.ofSeconds(11));
        var answer = ben.get(draft);
        assertThat(answer.text("status")).isEqualTo("refused");
        assertThat(answer.body().at("/refusal/reason").asString()).isEqualTo("gave-up");
        assertThat(row(draft)).doesNotContainKey("open_status").containsKey("expires_at");
    }

    /** Discarding needs no storage; what is there is cleared away once storage answers about it. And one draft's trouble isn't the others'. */
    @Test
    void discardedWhileStorageIsAway() {
        var drafts = new ArrayList<String>();
        for (int i = 0; i < 4; i++) {
            drafts.add(ben.sent());
        }
        var inTrouble = Set.of(drafts.get(0), drafts.get(1));
        STORAGE.fail(inTrouble::contains);
        drafts.forEach(draft -> assertThat(ben.discard(draft).status()).isEqualTo(204));
        drafts.forEach(draft -> assertThat(ben.discard(draft).status()).as("again").isEqualTo(204));
        drafts.forEach(draft -> isProblem(ben.get(draft), 404, "not-found"));
        sweep.sweep();
        assertThat(drafts).filteredOn(draft -> StorageServer.openUploads(draft) > 0).containsExactlyInAnyOrderElementsOf(inTrouble);
        assertThat(row(drafts.getFirst())).containsKey("open_status");
        STORAGE.fail(draft -> false);
        sweep.sweep();
        assertThat(drafts).allSatisfy(draft -> {
            assertThat(StorageServer.openUploads(draft)).isZero();
            assertThat(row(draft)).doesNotContainKey("open_status");
        });
    }

    /** A refused one has no parts any more: storage knows no such upload, which is as good. */
    @Test
    void discardedAfterARefusal() {
        var draft = ben.processing();
        ben.refused(draft, "damaged");
        assertThat(ben.discard(draft).status()).isEqualTo(204);
        sweep.sweep();
        assertThat(row(draft)).doesNotContainKey("open_status");
        assertThat(status(draft)).isEqualTo("discarded");
    }

    @Test
    void aPostedOneLeavesTheListAfterTenMinutes() {
        var draft = ben.processing();
        ben.ready(draft);
        assertThat(api.get(ben.id(), "/api/drafts").body().required("items")).hasSize(1);
        clock.move(Duration.ofMinutes(11));
        assertThat(api.get(ben.id(), "/api/drafts").body().required("items")).isEmpty();
        assertThat(ben.get(draft).text("status")).isEqualTo("posted");
    }

    private void later(Duration by) {
        clock.move(by);
        sweep.sweep();
    }
}
