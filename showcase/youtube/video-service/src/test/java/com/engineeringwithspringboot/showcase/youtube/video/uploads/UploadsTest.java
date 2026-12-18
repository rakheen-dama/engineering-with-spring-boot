package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.Api;
import com.engineeringwithspringboot.showcase.youtube.video.support.Contract;
import com.engineeringwithspringboot.showcase.youtube.video.support.StorageServer;
import com.engineeringwithspringboot.showcase.youtube.video.support.TestClips;
import com.engineeringwithspringboot.showcase.youtube.video.support.Together;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Uploading through the real upload door into real storage, with video-service's own key. */
class UploadsTest extends WholeTest {

    private static final int FULL = (int) Parts.BYTES;

    private Maker mara;

    @BeforeEach
    void emptyBench() {
        mara = new Maker("mara", api);
        jdbc.sql("UPDATE clips SET status = 'discarded', upload_id = NULL WHERE status IN ('opening', 'unfinished')").update();
    }

    @Test
    void fromAFileToAClip() {
        var opened = api.post("mara", "/api/uploads", Maker.file("Pulling a handle", FULL + 1000));
        Contract.fits("post", "/api/uploads", opened);
        assertThat(opened.status()).isEqualTo(201);
        assertThat(opened.body().required("parts").asInt()).isEqualTo(2);
        assertThat(opened.numbers("missing")).containsExactly(1, 2);
        var clip = UUID.fromString(opened.text("clipId"));

        var addresses = mara.addresses(clip, Maker.FINGERPRINT, 2, 1);
        Contract.fits("post", "/api/uploads/{id}/addresses", addresses);
        assertThat(addresses.body().at("/items/0/part").asInt()).as("in the order asked for").isEqualTo(2);
        assertThat(addresses.body().at("/items/0/url").asString())
                .startsWith(StorageServer.door() + "/clips/uploads/" + clip + "?")
                .contains("partNumber=2", "X-Amz-Expires=3600", "X-Amz-SignedHeaders=host").doesNotContain("checksum");

        var first = mara.send(clip, 1, FULL);
        var noted = mara.report(clip, 1, first);
        Contract.fits("put", "/api/uploads/{id}/parts/{part}", noted);
        assertThat(noted.body().toString()).isEqualTo("{\"part\":1,\"stored\":1,\"parts\":2}");
        assertThat(mara.onTheBench(clip).required("upload").toString()).isEqualTo("{\"parts\":2,\"stored\":1}");

        mara.send(clip, 2, 1000);                                        // and its report gets lost
        var state = mara.state(clip);
        Contract.fits("get", "/api/uploads/{id}", state);
        assertThat(state.numbers("stored")).as("storage is asked, not the reports").containsExactly(1, 2);
        assertThat(state.numbers("missing")).isEmpty();

        var finished = mara.finish(clip);
        Contract.fits("post", "/api/uploads/{id}/finish", finished);
        assertThat(finished.status()).isEqualTo(202);
        assertThat(finished.text("status")).isEqualTo("uploaded");
        // opened, 1 + 2 times addresses, a report, a look, finish
        assertThat(finished.fact("straight-to-storage"))
                .isEqualTo("5.2 MB went straight to storage; our services handled 7 small requests");
        assertThat(StorageServer.fileSize(clip)).isEqualTo(FULL + 1000);

        var shown = api.clip("mara", clip);
        Contract.fits("get", "/api/clips/{id}", shown);
        assertThat(shown.body().required("uploadedAt").isString()).isTrue();
        assertThat(shown.body().required("upload").isNull()).isTrue();
        assertThat(shown.facts()).contains("straight-to-storage");
    }

    /** Gap 9. */
    @Test
    void aFileOverTheLimitIsRefusedBeforeAnythingIsThere() {
        long limit = 5L << 30;                                           // the service's default, production's
        var before = count("SELECT count(*) FROM clips");

        var tooLarge = api.post("mara", "/api/uploads", Maker.file("Large", limit + 1));

        isProblem(tooLarge, 400, "invalid-request");
        Contract.fits("post", "/api/uploads", tooLarge);
        assertThat(tooLarge.body().at("/errors/0/field").asString()).isEqualTo("sizeBytes");
        assertThat(tooLarge.body().at("/errors/0/message").asString()).isEqualTo("at most 5 GB");
        assertThat(count("SELECT count(*) FROM clips")).isEqualTo(before);
        var largest = mara.open(limit);
        assertThat(mara.state(largest).body().required("parts").asInt()).isEqualTo(1024);
    }

    /** Gap 10: nothing is opened in storage for a request that the database would refuse. */
    @ParameterizedTest
    @ValueSource(strings = {
            "{'title':''}", "{}", "{'title':null,'summary':'','sizeBytes':1,'fingerprint':'F'}",
            "{'title':'  ','summary':'','sizeBytes':1,'fingerprint':'F'}",
            "{'title':'a','summary':'','sizeBytes':0,'fingerprint':'F'}",
            "{'title':'a','summary':'','sizeBytes':1.5,'fingerprint':'F'}",
            "{'title':'a','summary':'','sizeBytes':1,'fingerprint':'xyz'}",
            "{'title':'a','sizeBytes':1,'fingerprint':'F'}",
            "{'title':'a','summary':'','sizeBytes':1,'fingerprint':'F','mode':'single'}"})
    void aBadRequestLeavesNothingBehind(String body) {
        var before = count("SELECT count(*) FROM clips");
        var answer = api.post("mara", "/api/uploads", body.replace('\'', '"').replace("\"F\"", "\"" + Maker.FINGERPRINT + "\""));
        isProblem(answer, 400, "invalid-request");
        assertThat(count("SELECT count(*) FROM clips")).isEqualTo(before);
    }

    @Test
    void threeUnfinishedUploadsAreTheMostAlsoWhenTheyAreOpenedAtOnce() {
        var answers = Together.run(12, i -> api.post("mara", "/api/uploads", Maker.file("Clip " + i, 10)));

        assertThat(answers.stream().filter(a -> a.status() == 201)).hasSize(3);
        answers.stream().filter(a -> a.status() != 201).forEach(a -> isProblem(a, 409, "too-many-unfinished"));
        assertThat(count("SELECT count(*) FROM clips WHERE maker = 'mara' AND status IN ('opening', 'unfinished')")).isEqualTo(3);
        new Maker("tomas", api).open(10);                                // somebody else's don't count

        var overview = api.get("mara", "/api/uploads");
        Contract.fits("get", "/api/uploads", overview);
        assertThat(overview.body().required("items")).hasSize(3);
        assertThat(overview.body().at("/limits/unfinished").asInt()).isEqualTo(3);

        var clip = UUID.fromString(overview.body().at("/items/0/id").asString());
        assertThat(mara.discard(clip).status()).isEqualTo(204);
        mara.open(10);
    }

    /** Chrome sends a POST again by itself when a connection breaks before the answer. */
    @Test
    void theSameRequestTwiceOpensOneUpload() {
        var key = key();
        int before = StorageServer.openUploads();
        var first = api.post("mara", "/api/uploads", Maker.file("Twice", 10), key);
        Contract.fits("post", "/api/uploads", first);
        assertThat(first.status()).isEqualTo(201);
        var clip = UUID.fromString(first.text("clipId"));
        mara.send(clip, 1, 10);

        var again = api.post("mara", "/api/uploads", Maker.file("Twice", 10), key);

        assertThat(again.status()).isEqualTo(201);
        assertThat(again.text("clipId")).isEqualTo(clip.toString());
        assertThat(again.numbers("stored")).as("as it is now").containsExactly(1);
        assertThat(unfinished("mara")).isEqualTo(1);
        assertThat(StorageServer.openUploads()).isEqualTo(before + 1);

        mara.open(10);
        mara.open(10);
        assertThat(api.post("mara", "/api/uploads", Maker.file("Twice", 10), key).status()).as("counts once").isEqualTo(201);
        isProblem(api.post("mara", "/api/uploads", Maker.file("Fourth", 10), key()), 409, "too-many-unfinished");
        assertThat(api.post("tomas", "/api/uploads", Maker.file("Twice", 10), key).text("clipId"))
                .as("somebody else's key is another one").isNotEqualTo(clip.toString());
    }

    @Test
    void theSameRequestManyTimesAtTheSameMomentOpensOneUpload() {
        for (int round = 0; round < 3; round++) {
            var key = key();
            int rows = unfinished("mara"), uploads = StorageServer.openUploads();

            var answers = Together.run(10, i -> api.post("mara", "/api/uploads", Maker.file("At once", 10), key));

            assertThat(answers).allSatisfy(a -> assertThat(a.status()).as("%s", a.body()).isEqualTo(201));
            assertThat(answers.stream().map(a -> a.text("clipId")).distinct()).hasSize(1);
            assertThat(unfinished("mara")).isEqualTo(rows + 1);
            assertThat(StorageServer.openUploads()).isEqualTo(uploads + 1);
        }
    }

    @Test
    void aKeyStandsForOneAnnouncement() {
        var key = key();
        var clip = UUID.fromString(api.post("mara", "/api/uploads", Maker.file("First", 10), key).text("clipId"));
        for (var other : List.of(Maker.file("Second", 10), Maker.file("First", 11),
                Maker.file("First", 10).replace("How it is done", "Something else"),
                Maker.file("First", 10).replace(Maker.FINGERPRINT, "a".repeat(64)))) {
            var answer = api.post("mara", "/api/uploads", other, key);
            isProblem(answer, 400, "invalid-request");
            assertThat(answer.body().at("/errors/0/field").asString()).isEqualTo("Idempotency-Key");
        }
        for (var bad : List.of("short", "x".repeat(65), "with a blank", "")) {
            var answer = api.post("mara", "/api/uploads", Maker.file("First", 10), bad);
            isProblem(answer, 400, "invalid-request");
            assertThat(answer.body().at("/errors/0/field").asString()).isEqualTo("Idempotency-Key");
        }
        assertThat(unfinished("mara")).isEqualTo(1);

        mara.send(clip, 1, 10);
        mara.finish(clip);
        isProblem(api.post("mara", "/api/uploads", Maker.file("First", 10), key), 409, "upload-finished");

        var discarded = key();
        mara.discard(UUID.fromString(api.post("mara", "/api/uploads", Maker.file("Gone", 10), discarded).text("clipId")));
        isProblem(api.post("mara", "/api/uploads", Maker.file("Gone", 10), discarded), 404, "not-found");
        assertThat(unfinished("mara")).isZero();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private int unfinished(String maker) {
        return (int) count("SELECT count(*) FROM clips WHERE maker = ? AND status IN ('opening', 'unfinished')", maker);
    }

    /** Gap 12. */
    @Test
    void anotherFileOfTheSameSizeGetsNoAddresses() {
        var clip = mara.open(10);
        isProblem(mara.addresses(clip, "a".repeat(64), 1), 409, "different-file");
        assertThat(mara.addresses(clip, Maker.FINGERPRINT, 1).status()).isEqualTo(200);
    }

    @Test
    void onlyPartsOfThisUploadGetAnAddress() {
        var clip = mara.open(FULL + 1);
        isProblem(mara.addresses(clip, Maker.FINGERPRINT, 1, 3), 400, "invalid-request");
        isProblem(mara.addresses(clip, Maker.FINGERPRINT, 0), 400, "invalid-request");
        isProblem(mara.addresses(clip, Maker.FINGERPRINT, 1, 1), 400, "invalid-request");
        isProblem(mara.addresses(clip, Maker.FINGERPRINT), 400, "invalid-request");
        isProblem(mara.addresses(clip, Maker.FINGERPRINT, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20,
                21), 400, "invalid-request");
    }

    /** Gap 8, our half of it: an address opens one part of one upload, for PUT, and only through the door. */
    @Test
    void anAddressIsForOnePartOnly() {
        var clip = mara.open(FULL + 1);
        var address = mara.address(clip, 1);
        assertThat(Maker.http("PUT", address.replace("partNumber=1", "partNumber=2"), 1).statusCode()).isEqualTo(403);
        assertThat(Maker.http("GET", address, 0).statusCode()).isEqualTo(403);
        assertThat(Maker.http("PUT", address.substring(0, address.indexOf('?')), 1).statusCode()).isEqualTo(403);
        assertThat(mara.state(clip).numbers("stored")).isEmpty();
    }

    @Test
    void aPartCountsOnlyAsStorageHasIt() {
        var clip = mara.open(FULL + 1000);
        isProblem(mara.report(clip, 1, "\"nothing\""), 409, "part-not-stored");
        var tooShort = mara.send(clip, 1, 999);
        isProblem(mara.report(clip, 1, tooShort), 409, "part-not-stored");
        assertThat(mara.state(clip).numbers("stored")).isEmpty();
        var missing = mara.finish(clip);
        isProblem(missing, 409, "parts-missing");
        Contract.fits("post", "/api/uploads/{id}/finish", missing);
        assertThat(missing.numbers("missing")).containsExactly(1, 2);
        assertThat(status(clip)).isEqualTo("unfinished");

        var etag = mara.send(clip, 1, FULL);
        isProblem(mara.report(clip, 1, "\"another\""), 409, "part-not-stored");
        assertThat(mara.report(clip, 1, etag.replace("\"", "")).status()).as("without the quotes").isEqualTo(200);
        assertThat(mara.report(clip, 1, etag).body().required("stored").asInt()).as("twice is once").isEqualTo(1);
        isProblem(mara.report(clip, 3, etag), 400, "invalid-request");
        isProblem(mara.report(clip, 0, etag), 400, "invalid-request");
        assertThat(mara.finish(clip).numbers("missing")).containsExactly(2);
    }

    /** Gap 11: the first answer may have got lost, so the second must be as good. */
    @Test
    void finishingCanBeRepeatedWhateverHasBecomeOfTheClip() {
        var clip = mara.open(10);
        mara.send(clip, 1, 10);
        assertThat(mara.finish(clip).status()).isEqualTo(202);
        int version = version(clip);

        assertThat(mara.finish(clip).status()).isEqualTo(202);
        assertThat(mara.finish(clip).text("status")).isEqualTo("uploaded");
        assertThat(version(clip)).isEqualTo(version);
        api.start(clip);
        assertThat(mara.finish(clip).text("status")).isEqualTo("processing");

        isProblem(mara.state(clip), 409, "upload-finished");
        isProblem(mara.addresses(clip, Maker.FINGERPRINT, 1), 409, "upload-finished");
        isProblem(mara.report(clip, 1, "x"), 409, "upload-finished");
        isProblem(mara.discard(clip), 409, "upload-finished");
    }

    @Test
    void somebodyElsesUploadIsntThere() {
        var clip = mara.open(10);
        var tomas = new Maker("tomas", api);
        for (var answer : new Api.Reply[] {tomas.state(clip),
                tomas.addresses(clip, Maker.FINGERPRINT, 1), tomas.report(clip, 1, "x"), tomas.finish(clip), tomas.discard(clip),
                api.clip("tomas", clip), api.clip("ines", clip), api.get("mara", "/api/uploads/not-an-id"),
                mara.state(UUID.randomUUID())}) {
            isProblem(answer, 404, "not-found");
        }
        var ines = new Maker("ines", api);
        for (var answer : new Api.Reply[] {ines.state(clip),
                ines.finish(clip), ines.discard(clip), api.post("ines", "/api/uploads", "{}"), api.get("ines", "/api/uploads"),
                api.get("ines", "/api/bench/clips")}) {
            isProblem(answer, 403, "makers-only");
        }
        assertThat(status(clip)).isEqualTo("unfinished");
    }

    @Test
    void aDiscardedUploadIsGoneForEverybody() {
        var clip = mara.open(10);
        mara.send(clip, 1, 10);
        assertThat(mara.discard(clip).status()).isEqualTo(204);
        assertThat(mara.discard(clip).status()).as("the second time").isEqualTo(204);
        isProblem(mara.state(clip), 404, "not-found");
        isProblem(mara.finish(clip), 404, "not-found");
        isProblem(api.clip("mara", clip), 404, "not-found");
        assertThat(mara.onTheBench(clip)).isNull();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void nothingSecretIsLogged(CapturedOutput output) {
        var clip = mara.open(10);
        var address = mara.address(clip, 1);
        mara.send(clip, 1, 10);
        mara.finish(clip);
        api.start(clip);
        api.published(clip, TestClips.published(90));
        var watch = api.get("ines", "/api/clips/" + clip + "/watch").text("playlistUrl");
        mara.address(mara.open(10), 1);
        assertThat(output.getAll()).doesNotContain("X-Amz-Signature", "uploadId=", address, watch, watch.split("/")[4],
                StorageServer.SECRET, StorageServer.EDGE_SECRET);
    }
}
