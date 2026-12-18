package com.engineeringwithspringboot.showcase.youtube.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/**
 * The main flow once, through every part: a maker sends a file straight to storage in parts, storage announces it, it is
 * processed and published, and a learner watches a piece through the edge and picks the clip up again. What goes wrong on the
 * way is each service's tests' and the journeys' business (qa/).
 */
class MainFlowTest {

    @Test
    void aFileBecomesAClipThatSomebodyWatchesAndPicksUpAgain() {
        try (var benchreel = new Benchreel().start()) {
            var mara = new Caller(benchreel.url(), "mara");
            var ines = new Caller(benchreel.url(), "ines");
            await().atMost(Duration.ofMinutes(1)).until(() ->
                    mara.get("/api/system/health").required("status").asString().equals("UP"));
            theServicesOfferWhatTheContractSays(mara);

            var id = upload(mara, Media.clip());
            ines.ask(404, "GET", "/api/clips/" + id, null);                 // not before it is ready

            var clip = awaitReady(mara, id);
            assertThat(clip.required("lengthSeconds").asDouble()).isBetween(11.9, 12.1);
            assertThat(clip.at("/processing/workflowId").asString()).isEqualTo("process-" + id);
            for (var count : List.of("total", "done", "tries")) {           // 3 pieces in 3 qualities, each made once
                assertThat(clip.at("/processing/pieces/" + count).asInt()).as(count).isEqualTo(9);
            }

            assertThat(ines.get("/api/shelf").at("/benches/0/clips/0/id").asString()).isEqualTo(id);
            watch(ines.get("/api/clips/" + id + "/watch").required("playlistUrl").asString());
            pickUpAgain(ines, id);
            assertThat(new Caller(benchreel.url(), "wil").get("/api/positions").required("items")).isEmpty();
        }
    }

    /** Every public operation is in its owner's docs, and nothing else is. */
    private static void theServicesOfferWhatTheContractSays(Caller anybody) {
        Map<String, Map<String, Map<String, Map<String, ?>>>> contract = new Yaml().load(contract());
        for (var service : List.of("video-service", "processing-service")) {
            var promised = new TreeSet<String>();
            contract.get("paths").forEach((path, methods) -> methods.forEach((method, operation) -> {
                if (service.equals(operation.get("x-service"))) {
                    promised.add(method + " " + path);
                }
            }));
            var offered = new TreeSet<String>();
            anybody.get("/api/docs/" + service).required("paths").properties().forEach(path ->
                    path.getValue().propertyNames().forEach(method -> offered.add(method + " " + path.getKey())));
            assertThat(offered).as(service).isEqualTo(promised);
        }
    }

    private static String contract() {
        try {
            return Files.readString(Path.of("../contracts/openapi/public-api.yaml"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** As the page does it: announce, ask for addresses, send the parts to storage, report them, finish. */
    private static String upload(Caller maker, byte[] file) {
        var fingerprint = Media.fingerprint(file);
        var opened = maker.ask(201, "POST", "/api/uploads", Map.of("title", "Centring clay", "summary", "How to centre a lump of clay",
                "sizeBytes", file.length, "fingerprint", fingerprint));
        var id = opened.required("clipId").asString();
        int size = opened.required("partBytes").asInt();
        var parts = IntStream.rangeClosed(1, opened.required("parts").asInt()).boxed().toList();
        assertThat(parts).as("more than one").hasSizeGreaterThan(1);

        var addresses = maker.ask(200, "POST", "/api/uploads/" + id + "/addresses", Map.of("fingerprint", fingerprint, "parts", parts));
        for (var address : addresses.required("items")) {
            int part = address.required("part").asInt();
            var sent = Caller.at(address.required("url").asString(), "PUT", BodyPublishers.ofByteArray(
                    Arrays.copyOfRange(file, (part - 1) * size, Math.min(file.length, part * size))));
            assertThat(sent.statusCode()).as("part %s: %s", part, new String(sent.body(), UTF_8)).isEqualTo(200);
            maker.ask(200, "PUT", "/api/uploads/" + id + "/parts/" + part,
                    Map.of("etag", sent.headers().firstValue("ETag").orElseThrow()));
        }
        maker.ask(202, "POST", "/api/uploads/" + id + "/finish", null);
        maker.ask(202, "POST", "/api/uploads/" + id + "/finish", null);     // an answer that got lost
        return id;
    }

    /** Storage's event takes about 5 s, transcoding a few more. Nobody asks for anything. */
    private static JsonNode awaitReady(Caller maker, String id) {
        return await().atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofMillis(500)).until(() -> {
            var clip = maker.get("/api/clips/" + id);
            assertThat(clip.required("status").asString()).as(clip.toString()).isNotEqualTo("refused");
            return clip;
        }, clip -> clip.required("status").asString().equals("ready"));
    }

    /** From the signed address to a piece, following the playlists' own relative addresses. */
    private static void watch(String playlistUrl) {
        var all = published(playlistUrl);
        assertThat(all).contains("720p/index.m3u8", "480p/index.m3u8", "240p/index.m3u8", "sound/index.m3u8");
        for (var playlist : List.of("720p/index.m3u8", "sound/index.m3u8")) {
            var address = URI.create(playlistUrl).resolve(playlist);
            var pieces = published(address.toString()).lines().filter(line -> line.endsWith(".m4s")).toList();
            assertThat(pieces).as(playlist).hasSize(3);

            var piece = address.resolve(pieces.getFirst()).toString();
            var first = Caller.at(piece);
            assertThat(first.statusCode()).isEqualTo(200);
            assertThat(first.body()).isNotEmpty();
            assertThat(cache(first)).isEqualTo("MISS");
            assertThat(cache(Caller.at(piece))).as("the second viewer's doesn't come from storage").isEqualTo("HIT");
        }
        var altered = playlistUrl.replaceFirst("/v/(.)", playlistUrl.contains("/v/A") ? "/v/B" : "/v/A");
        assertThat(Caller.at(altered).statusCode()).as("somebody else's token").isEqualTo(403);
    }

    private static String published(String playlist) {
        var answer = Caller.at(playlist);
        assertThat(answer.statusCode()).as("a playlist, from the edge").isEqualTo(200);
        return new String(answer.body(), UTF_8);
    }

    private static String cache(HttpResponse<?> answer) {
        return answer.headers().firstValue("X-Cache-Status").orElse("not said");
    }

    private static void pickUpAgain(Caller learner, String id) {
        var viewing = learner.ask(201, "POST", "/api/clips/" + id + "/viewings", null);
        assertThat(viewing.required("startAt").asDouble()).isZero();
        assertThat(learner.get("/api/positions").required("items")).as("opening a clip saves nothing").isEmpty();

        var saved = learner.ask(200, "PUT", "/api/clips/" + id + "/position",
                Map.of("viewing", viewing.required("viewing").asLong(), "order", 1, "position", 5.5));
        assertThat(saved.required("result").asString()).isEqualTo("saved");

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {        // a first position may be 5 s late in the list
            var offered = learner.get("/api/positions").required("items");
            assertThat(offered).hasSize(1);
            assertThat(offered.at("/0/clip/id").asString()).isEqualTo(id);
            assertThat(offered.at("/0/position").asDouble()).isEqualTo(5.5);
        });
        assertThat(learner.ask(201, "POST", "/api/clips/" + id + "/viewings", null).required("startAt").asDouble()).isEqualTo(5.5);
    }
}
