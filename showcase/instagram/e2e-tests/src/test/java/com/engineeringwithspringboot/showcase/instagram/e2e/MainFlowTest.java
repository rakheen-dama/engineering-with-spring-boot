package com.engineeringwithspringboot.showcase.instagram.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpRequest.BodyPublishers;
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
 * The main flow once, through every part: somebody sends a photo through the upload door in parts, storage announces it, it is made
 * into files and posted, and it is in a follower's feed until they unfollow. What goes wrong on the way is each service's tests' and
 * the journeys' business (qa/).
 */
class MainFlowTest {

    @Test
    void aPhotoReachesAFollowerUntilTheyUnfollow() {
        try (var halfstop = new Halfstop().start()) {
            var ana = new Caller(halfstop.url(), "ana");
            var ben = new Caller(halfstop.url(), "ben");
            var cleo = new Caller(halfstop.url(), "cleo");
            everythingIsReady(ana);
            theServicesOfferWhatTheContractSays(ana);

            assertThat(ana.get("/api/feed").required("items")).as("nobody followed yet").isEmpty();      // and from here on she is a reader
            assertThat(cleo.get("/api/feed").required("items")).isEmpty();
            assertThat(ana.ask(200, "PUT", "/api/people/ben/follow", null).required("followedByMe").asBoolean()).isTrue();

            var draft = upload(ben, Photo.jpeg());
            ana.ask(404, "GET", "/api/drafts/" + draft, null);                 // nobody else's business
            ana.ask(404, "GET", "/api/posts/" + draft, null);                  // and not a post

            var post = awaitPosted(ben, draft);
            assertThat(post).as("the post's id is its own").isNotEqualTo(draft);
            assertThat(ben.ask(202, "POST", "/api/drafts/" + draft + "/finish", null).required("postId").asString()).isEqualTo(post);
            storageHadAnnouncedIt(ben, draft);
            ben.ask(404, "GET", "/api/posts/" + draft, null);

            var seen = awaitInFeed(ana, post);
            assertThat(seen.required("authorId").asString()).isEqualTo("ben");
            assertThat(seen.required("caption").asString()).isEqualTo("Snow on channel 4");
            itsFilesAreAtTheEdge(seen);
            assertThat(ana.get("/api/feed/newest").at("/items/0/postId").asString()).isEqualTo(post);
            await().atMost(Duration.ofSeconds(10)).until(() -> ana.get("/api/posts/" + post + "/copies"),
                    copies -> copies.required("copies").asInt() == 1 && copies.required("parts").asInt() == 1);
            assertThat(cleo.get("/api/feed").required("items")).as("she doesn't follow Ben").isEmpty();
            assertThat(ben.get("/api/feed").required("items")).as("nobody's own are in their feed").isEmpty();
            onBensProfile(ana, post);

            assertThat(ana.ask(200, "DELETE", "/api/people/ben/follow", null).required("followedByMe").asBoolean()).isFalse();
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                var feed = ana.get("/api/feed");
                assertThat(feed.required("items")).isEmpty();
                assertThat(feed.required("partial").asBoolean()).isFalse();
            });
            onBensProfile(ana, post);
        }
    }

    private static void everythingIsReady(Caller anybody) {
        await().atMost(Duration.ofMinutes(1)).untilAsserted(() -> {
            var health = anybody.get("/api/system/health");
            assertThat(health.required("status").asString()).as(health.toString()).isEqualTo("UP");
            assertThat(health.required("services").propertyNames())
                    .containsExactly("gateway", "post-service", "follow-service", "feed-api", "feed-worker", "processing-service");
        });
        await().atMost(Duration.ofSeconds(30)).ignoreExceptions().untilAsserted(() ->      // the accounts are put in after the start
                assertThat(anybody.get("/api/people").required("items").valueStream().map(person -> person.required("id").asString()))
                        .containsExactly("ana", "ben", "cleo", "dan", "the-gallery"));
    }

    /** Every public operation is in its owner's docs, and nothing else is. */
    private static void theServicesOfferWhatTheContractSays(Caller anybody) {
        Map<String, Map<String, Map<String, Object>>> contract = new Yaml().load(contract());
        for (var service : List.of("post-service", "follow-service", "feed-service", "processing-service")) {
            var promised = new TreeSet<String>();
            contract.get("paths").forEach((path, methods) -> methods.forEach((method, item) -> {
                if (item instanceof Map<?, ?> operation && service.equals(operation.get("x-service"))) {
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

    /** As the page does it: announce, ask for addresses, send the parts through the door, report them, finish. */
    private static String upload(Caller sender, byte[] file) {
        var fingerprint = Photo.fingerprint(file);
        var announcement = Map.of("kind", "photo", "caption", "Snow on channel 4", "sizeBytes", file.length, "fingerprint", fingerprint);
        var key = Map.of("Idempotency-Key", "e2e-main-flow-0001");
        var draft = sender.ask(201, "POST", "/api/drafts", announcement, key);
        var id = draft.required("id").asString();
        assertThat(sender.ask(200, "POST", "/api/drafts", announcement, key).required("id").asString()).as("an answer that got lost").isEqualTo(id);

        int size = sender.get("/api/drafts/" + id + "/upload").required("partBytes").asInt();
        var parts = IntStream.rangeClosed(1, draft.at("/upload/parts").asInt()).boxed().toList();
        assertThat(parts).as("more than one").hasSizeGreaterThan(1);
        var addresses = sender.ask(200, "POST", "/api/drafts/" + id + "/addresses", Map.of("fingerprint", fingerprint, "parts", parts));
        for (var address : addresses.required("items")) {
            int part = address.required("part").asInt();
            var sent = Caller.at(address.required("url").asString(), "PUT", BodyPublishers.ofByteArray(
                    Arrays.copyOfRange(file, (part - 1) * size, Math.min(file.length, part * size))));
            assertThat(sent.statusCode()).as("part %s: %s", part, new String(sent.body(), UTF_8)).isEqualTo(200);
            sender.ask(200, "PUT", "/api/drafts/" + id + "/parts/" + part, Map.of("etag", sent.headers().firstValue("ETag").orElseThrow()));
        }
        sender.ask(202, "POST", "/api/drafts/" + id + "/finish", null);
        return id;
    }

    /** Storage's event takes about 5 s, making the files a few more. Nobody asks for anything. */
    private static String awaitPosted(Caller sender, String draft) {
        return await().atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofMillis(500)).until(() -> {
            var now = sender.get("/api/drafts/" + draft);
            assertThat(now.required("status").asString()).as(now.toString()).isNotEqualTo("refused");
            return now;
        }, now -> now.required("status").asString().equals("posted")).required("postId").asString();
    }

    /** A file that nobody announces is posted too, found by asking, about 90 s later: here storage's event has to have arrived. */
    private static void storageHadAnnouncedIt(Caller sender, String draft) {
        var steps = await().atMost(Duration.ofSeconds(15)).until(() -> sender.get("/api/drafts/" + draft + "/steps"),
                now -> now.required("step").asString().equals("finished"));           // the run ends a moment after the draft is posted
        assertThat(steps.required("facts").valueStream().filter(fact -> fact.required("key").asString().equals("announced"))
                .map(fact -> fact.required("text").asString())).singleElement().asString().startsWith("Storage announced the file");
    }

    private static JsonNode awaitInFeed(Caller reader, String post) {
        return await().atMost(Duration.ofSeconds(15)).until(() -> reader.get("/api/feed"),
                feed -> feed.at("/items/0/id").asString("").equals(post) && feed.required("items").size() == 1).at("/items/0");
    }

    /** Every size in both formats, whole, and the second reader's comes from the edge's own copy. */
    private static void itsFilesAreAtTheEdge(JsonNode post) {
        assertThat(post.required("preview").asString()).startsWith("data:image/webp;base64,").hasSizeLessThanOrEqualTo(1_024);
        assertThat(post.required("video").isNull()).isTrue();
        assertThat(post.required("pictures").valueStream().map(picture -> picture.required("width").asInt())).containsExactly(320, 640, 1080);
        for (var picture : post.required("pictures")) {
            int width = picture.required("width").asInt();
            int height = picture.required("height").asInt();
            assertThat(height).isEqualTo(width * Photo.HEIGHT / Photo.WIDTH);

            var jpeg = published(picture.required("jpegUrl").asString(), "image/jpeg");
            assertThat(List.of(Photo.open(jpeg).getWidth(), Photo.open(jpeg).getHeight())).containsExactly(width, height);
            var webp = published(picture.required("webpUrl").asString(), "image/webp");
            assertThat(new String(webp, 0, 4, UTF_8) + new String(webp, 8, 4, UTF_8)).isEqualTo("RIFFWEBP");
        }
    }

    private static byte[] published(String address, String type) {
        var first = Caller.at(address);
        assertThat(first.statusCode()).as(address).isEqualTo(200);
        assertThat(first.headers().firstValue("Content-Type")).hasValue(type);
        assertThat(first.headers().firstValue("X-Cache-Status")).hasValue("MISS");
        assertThat(Caller.at(address).headers().firstValue("X-Cache-Status")).hasValue("HIT");
        return first.body();
    }

    private static void onBensProfile(Caller reader, String post) {
        var posts = reader.get("/api/people/ben/posts");
        assertThat(posts.required("total").asInt()).isEqualTo(1);
        assertThat(posts.at("/items/0/id").asString()).isEqualTo(post);
    }
}
