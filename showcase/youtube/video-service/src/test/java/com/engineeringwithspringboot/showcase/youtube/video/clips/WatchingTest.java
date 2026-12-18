package com.engineeringwithspringboot.showcase.youtube.video.clips;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.Contract;
import com.engineeringwithspringboot.showcase.youtube.video.support.StorageServer;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** The shelf, the benches and single clips: who sees what, and the addresses to play them from. */
class WatchingTest extends WholeTest {

    @Test
    void theRealEdgeOpensASignedAddressAndNothingElse() throws Exception {
        var clip = clips.ready("mara");
        StorageServer.publish(clip, "master.m3u8", "#EXTM3U");
        StorageServer.publish(clip, "still.jpg", "a picture");

        var watch = api.get("ines", "/api/clips/" + clip + "/watch");

        Contract.fits("get", "/api/clips/{id}/watch", watch);
        var url = watch.text("playlistUrl");
        assertThat(url).startsWith(StorageServer.edge() + "/v/").endsWith("/" + clip + "/master.m3u8");
        assertThat(fetch(url).body()).isEqualTo("#EXTM3U");
        assertThat(fetch(api.clip("wil", clip).text("stillUrl")).body()).isEqualTo("a picture");
        var token = url.split("/")[4];
        assertThat(fetch(url.replace(token, (token.startsWith("A") ? "B" : "A") + token.substring(1))).statusCode()).isEqualTo(403);
        assertThat(Duration.between(Instant.now(), Instant.parse(watch.text("expiresAt"))))
                .isBetween(Duration.ofMinutes(359), Duration.ofHours(6));
        assertThat(url.split("/")[5]).isEqualTo("" + Instant.parse(watch.text("expiresAt")).getEpochSecond());
        assertThat(watch.body().required("qualities").get(0).required("name").asString()).isEqualTo("720p");
        assertThat(watch.body().required("sound").asBoolean()).isTrue();
    }

    private static HttpResponse<String> fetch(String url) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"opening", "unfinished", "finishing", "uploaded", "processing", "refused", "discarded"})
    void aClipThatIsntReadyIsItsMakersOnly(String status) {
        var clip = clips.in(status, "mara");
        for (var person : List.of("ines", "tomas")) {
            isProblem(api.clip(person, clip), 404, "not-found");
            isProblem(api.clip(person, clip), 404, "not-found");                 // from Redis, the second time
        }
        boolean shown = !status.equals("opening") && !status.equals("discarded");
        assertThat(api.clip("mara", clip).status()).isEqualTo(shown ? 200 : 404);
        isProblem(api.get("mara", "/api/clips/" + clip + "/watch"), 404, "not-found");
        isProblem(api.post("mara", "/api/clips/" + clip + "/viewings", null), 404, "not-found");
        isProblem(api.report("mara", clip, 1, 1, 5), 404, "not-found");
        assertThat(api.get("ines", "/api/shelf").body().toString()).doesNotContain(clip.toString());
        assertThat(api.get("ines", "/api/benches/kiln-lane/clips?limit=50").body().toString()).doesNotContain(clip.toString());
        assertThat(api.get("mara", "/api/bench/clips?limit=50").body().toString().contains(clip.toString())).isEqualTo(shown);
    }

    @Test
    void whatEverybodySeesAndWhatOnlyTheMakerSees() {
        var clip = clips.ready("mara");
        var own = api.clip("mara", clip);
        var other = api.clip("ines", clip);
        Contract.fits("get", "/api/clips/{id}", own);
        Contract.fits("get", "/api/clips/{id}", other);
        assertThat(own.body().at("/processing/pieces/tries").asInt()).isEqualTo(10);
        assertThat(own.body().required("sizeBytes").asLong()).isEqualTo(12_000_000);
        assertThat(own.fact("straight-to-storage")).isEqualTo("12.0 MB went straight to storage; our services handled 1 small requests");
        assertThat(other.body().required("processing").isNull()).isTrue();
        assertThat(other.body().required("sizeBytes").isNull()).isTrue();
        assertThat(other.facts()).containsExactly("details-from-cache");
    }

    @Test
    void theShelfHasTheNewestClipsOfEachBenchAndTheRestInPages() {
        jdbc.sql("UPDATE clips SET ready_at = ready_at - interval '30 days' WHERE status = 'ready'").update();
        clips.ready("tomas");
        var newest = new ArrayList<String>();
        for (int i = 0; i < 15; i++) {
            newest.addFirst(clips.ready("mara").toString());
        }
        jdbc.sql("UPDATE clips SET ready_at = (SELECT max(ready_at) FROM clips WHERE maker = 'mara')"
                + " WHERE id = cast(? AS uuid)").param(newest.get(1)).update();   // two in the same moment
        var order = jdbc.sql("SELECT id::text FROM clips WHERE maker = 'mara' AND status = 'ready'"
                + " ORDER BY ready_at DESC, id DESC LIMIT 15").query(String.class).list();

        var shelf = api.get("ines", "/api/shelf");

        Contract.fits("get", "/api/shelf", shelf);
        var first = shelf.body().required("benches").get(0);
        assertThat(first.at("/bench/id").asString()).isEqualTo("kiln-lane");
        assertThat(first.at("/bench/name").asString()).isEqualTo("Kiln Lane Pottery");
        assertThat(shelf.body().required("benches").get(1).at("/bench/id").asString()).isEqualTo("spoke-and-chain");
        assertThat(ids(first.required("clips"))).isEqualTo(order.subList(0, 12));

        var cursor = first.required("nextCursor").asString();
        var page = api.get("ines", "/api/benches/kiln-lane/clips?limit=3&cursor=" + cursor);
        Contract.fits("get", "/api/benches/{bench}/clips", page);
        assertThat(ids(page.body().required("items"))).isEqualTo(order.subList(12, 15));

        isProblem(api.get("ines", "/api/benches/spoke-and-chain/clips?cursor=" + cursor), 400, "invalid-request");
        isProblem(api.get("ines", "/api/benches/kiln-lane/clips?cursor=made-up"), 400, "invalid-request");
        isProblem(api.get("ines", "/api/benches/kiln-lane/clips?limit=51"), 400, "invalid-request");
        isProblem(api.get("ines", "/api/benches/kiln-lane/clips?limit=0"), 400, "invalid-request");
        isProblem(api.get("ines", "/api/benches/nobodys/clips"), 404, "not-found");
        isProblem(api.get("ines", "/api/benches/a%00b/clips"), 400, "invalid-request");
    }

    @Test
    void aMakersOwnClipsInPages() {
        var made = new ArrayList<String>();
        for (int i = 0; i < 5; i++) {
            made.addFirst(clips.in(i % 2 == 0 ? "uploaded" : "refused", "tomas").toString());
        }
        var seen = new ArrayList<String>();
        String cursor = "";
        for (int page = 0; page < 3; page++) {
            var answer = api.get("tomas", "/api/bench/clips?limit=2&cursor=" + cursor);
            Contract.fits("get", "/api/bench/clips", answer);
            seen.addAll(ids(answer.body().required("items")));
            cursor = answer.text("nextCursor");
        }
        assertThat(seen.subList(0, 5)).isEqualTo(made);
    }

    /** The page asks for the shelf every 10 s: the browser would load every picture again. */
    @Test
    void aPictureKeepsItsAddressForAWhile() throws Exception {
        var clip = clips.ready("mara");
        var first = api.clip("ines", clip).text("stillUrl");
        Thread.sleep(1_100);                                             // the next second
        var second = api.clip("ines", clip).text("stillUrl");
        if (!first.equals(second)) {                                     // unless the 10 minutes ended just now
            assertThat(api.clip("ines", clip).text("stillUrl")).isEqualTo(second);
        }
        assertThat(Long.parseLong(second.split("/")[5]) - Instant.now().getEpochSecond())
                .isBetween(6 * 3600L - 5, 6 * 3600L + 600);
    }

    @Test
    void whoIsAsking() {
        Contract.fits("get", "/api/people", api.get(null, "/api/people"));
        assertThat(api.get(null, "/api/people").body().required("items").valueStream().map(p -> p.required("id").asString()))
                .containsExactly("mara", "tomas", "ines", "wil");
        isProblem(api.get(null, "/api/shelf"), 400, "invalid-request");
        isProblem(api.get("nobody", "/api/shelf"), 401, "person-unknown");
        isProblem(api.clip("ines", UUID.randomUUID()), 404, "not-found");
        isProblem(api.get("ines", "/api/clips/1-1-1-1-1"), 404, "not-found");
        isProblem(api.get("ines", "/api/clips/a%00b"), 400, "invalid-request");
    }

    private static List<String> ids(JsonNode clips) {
        return clips.valueStream().map(c -> c.required("id").asString()).toList();
    }
}
