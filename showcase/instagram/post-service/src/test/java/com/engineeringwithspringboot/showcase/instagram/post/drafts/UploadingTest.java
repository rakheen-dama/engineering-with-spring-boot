package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static com.engineeringwithspringboot.showcase.instagram.post.support.Person.FINGERPRINT;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Person.PART;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.post.support.Contract;
import com.engineeringwithspringboot.showcase.instagram.post.support.Person;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import com.engineeringwithspringboot.showcase.instagram.post.support.StorageServer;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/** Parts on their way: storage says what has arrived, and only its owner sees a draft. */
@ExtendWith(OutputCaptureExtension.class)
class UploadingTest extends PostTest {

    @Test
    void fromTheFirstPartToTheLast(CapturedOutput output) {
        var draft = ben.draft("video", 2L * PART + 1000);
        var one = ben.send(draft, 1, PART);
        var three = ben.send(draft, 3, 1000);
        var noted = ben.report(draft, 1, one);
        Contract.fits("put", "/api/drafts/{draftId}/parts/{part}", noted);
        assertThat(noted.body().required("stored").asInt()).isEqualTo(1);
        assertThat(ben.report(draft, 1, one).body().required("stored").asInt()).as("reported twice, counted once").isEqualTo(1);

        var upload = ben.upload(draft);                             // the third one's report got lost
        Contract.fits("get", "/api/drafts/{draftId}/upload", upload);
        assertThat(numbers(upload.body().required("stored"))).containsExactly(1, 3);
        assertThat(numbers(upload.body().required("missing"))).containsExactly(2);
        assertThat(ben.get(draft).body().required("upload").toString()).isEqualTo("{\"parts\":3,\"stored\":1}");

        var early = ben.finish(draft);
        isProblem(early, 409, "parts-missing");
        assertThat(numbers(early.body().required("missing"))).containsExactly(2);
        assertThat(status(draft)).isEqualTo("uploading");

        ben.send(draft, 2, PART);
        var finished = ben.finish(draft);
        assertThat(finished.status()).isEqualTo(202);
        Contract.fits("post", "/api/drafts/{draftId}/finish", finished);
        assertThat(finished.text("status")).isEqualTo("uploaded");
        assertThat(finished.body().at("/facts/0/text").asString()).isEqualTo("10.0 MB went straight to storage, in 3 parts");
        assertThat(StorageServer.fileSize(draft)).isEqualTo(2L * PART + 1000);
        assertThat(three).isNotEmpty();
        assertThat(output.getAll()).as("an address is a permission").doesNotContain("X-Amz-Signature");
    }

    @Test
    void addressesAreForTheSameFileAndItsParts() {
        var draft = ben.draft("video", 2L * PART);
        var two = ben.addresses(draft, FINGERPRINT, 2, 1);
        Contract.fits("post", "/api/drafts/{draftId}/addresses", two);
        assertThat(two.body().at("/items/0/part").asInt()).isEqualTo(2);
        assertThat(two.body().at("/items/0/url").asString()).startsWith(StorageServer.door() + "/halfstop/uploads/" + draft + "?").contains("partNumber=2");
        isProblem(ben.addresses(draft, FINGERPRINT.replace('0', '1'), 1), 409, "different-file");
        isInvalid(ben.addresses(draft, FINGERPRINT, 1, 3), "parts[1]");
        isInvalid(ben.addresses(draft, FINGERPRINT, 1, 1), "parts");
        isInvalid(ben.addresses(draft, FINGERPRINT), "parts");
        isInvalid(ben.addresses(draft, FINGERPRINT, 0), "parts[0]");
    }

    @Test
    void aPartThatIsNotThereOrNotWholeIsNotNoted() {
        var draft = ben.draft("video", 2L * PART);
        isProblem(ben.report(draft, 1, "\"abc\""), 409, "part-not-stored");
        var cut = StorageServer.cutPart(draft, row(draft).get("upload_id").s(), 1, 1000);
        isProblem(ben.report(draft, 1, cut), 409, "part-not-stored");
        assertThat(numbers(ben.upload(draft).body().required("missing"))).containsExactly(1, 2);
        isInvalid(ben.report(draft, 3, "\"abc\""), "part");
        assertThat(ben.report(draft, 1, ben.send(draft, 1, PART)).status()).as("sent again").isEqualTo(200);
    }

    /** An address is signed for its part's length, so nobody stores more with it than they announced. */
    @Test
    void anAddressTakesItsPartAndNothingLongerOrShorter() {
        var draft = ben.draft("video", 2L * PART + 1000);
        var addresses = ben.addresses(draft, FINGERPRINT, 1, 3).body().required("items");
        var first = addresses.get(0).required("url").asString();
        var last = addresses.get(1).required("url").asString();
        for (int bytes : new int[] {0, 1000, PART - 1, PART + 1}) {
            assertThat(Person.http("PUT", first, bytes).statusCode()).as("part 1 with %d bytes", bytes).isEqualTo(403);
        }
        for (int bytes : new int[] {0, 999, 1001, PART}) {
            assertThat(Person.http("PUT", last, bytes).statusCode()).as("part 3 with %d bytes", bytes).isEqualTo(403);
        }
        assertThat(numbers(ben.upload(draft).body().required("missing"))).containsExactly(1, 2, 3);
        assertThat(Person.http("PUT", first, PART).statusCode()).isEqualTo(200);
        assertThat(Person.http("PUT", last, 1000).statusCode()).isEqualTo(200);
        assertThat(Person.http("PUT", last, 1000).statusCode()).as("sent again").isEqualTo(200);
        assertThat(numbers(ben.upload(draft).body().required("stored"))).containsExactly(1, 3);
    }

    @Test
    void nobodyElseSeesIt() {
        var ana = somebody();
        for (var draft : List.of(ben.draft("photo", 1000), ben.processing(), "74784566-a7e2-847d-a22d-52f383469a75", "not-an-id",
                "74784566-A7E2-847D-A22D-52F383469A75")) {
            isProblem(ana.get(draft), 404, "not-found");
            isProblem(ana.upload(draft), 404, "not-found");
            isProblem(ana.addresses(draft, FINGERPRINT, 1), 404, "not-found");
            isProblem(ana.report(draft, 1, "x"), 404, "not-found");
            isProblem(ana.finish(draft), 404, "not-found");
            isProblem(ana.discard(draft), 404, "not-found");
        }
        assertThat(api.get(ana.id(), "/api/drafts").body().required("items")).isEmpty();
    }

    @Test
    void onceItIsFinishedNothingIsTakenAnyMore() {
        var draft = ben.uploaded();
        isProblem(ben.upload(draft), 409, "draft-finished");
        isProblem(ben.addresses(draft, FINGERPRINT, 1), 409, "draft-finished");
        isProblem(ben.report(draft, 1, "x"), 409, "draft-finished");
        isProblem(ben.discard(draft), 409, "draft-finished");
    }

    @Test
    void theListIsTheOwnersNewestFirstWithTheLimits() {
        var discarded = ben.draft("photo", 1);
        ben.discard(discarded);
        var refused = ben.processing();
        ben.refused(refused, "damaged");
        var posted = ben.processing();
        ben.ready(posted);
        var open = ben.draft("photo", 1);
        var list = api.get(ben.id(), "/api/drafts");
        Contract.fits("get", "/api/drafts", list);
        assertThat(list.body().required("limits").toString())
                .isEqualTo("{\"photoBytes\":8388608,\"videoBytes\":209715200,\"videoSeconds\":90,\"captionCharacters\":2000,\"uploads\":10}");
        assertThat(list.body().required("items").valueStream().map(item -> item.required("id").asString())).containsExactly(open, posted, refused);
        assertThat(list.body().at("/items/2/refusal").toString()).isEqualTo("{\"reason\":\"damaged\",\"text\":\"Because.\"}");
    }

    private static List<Integer> numbers(JsonNode list) {
        return list.valueStream().map(JsonNode::asInt).toList();
    }
}
