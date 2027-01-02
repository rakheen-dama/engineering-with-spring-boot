package com.engineeringwithspringboot.showcase.instagram.processing.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.showcase.instagram.processing.support.Compose;
import com.engineeringwithspringboot.showcase.instagram.processing.support.FakePostService;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Films;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Infra;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Photos;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What depends on the image: Debian's ffmpeg, the limits around it, and what is left when the container is killed. Storage
 * announces the files itself, through the relay.
 */
@Tag("image")
class ImageTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final byte[] PHOTO = Photos.jpeg(Photos.written(Photos.stored(Photos.upright(900, 600), 6), "jpg"), 6);
    private static FakePostService post;
    private static ServiceContainer service;
    private static S3Client uploads;
    private static S3Client admin;

    @BeforeAll
    static void start() {
        post = new FakePostService(Compose.secret("PROCESSING_TO_POST_TOKEN"));
        service = new ServiceContainer(post);
        uploads = Infra.storageAs("post-service", "POST_STORAGE_SECRET");
        admin = Infra.storageAs("storage-admin", "STORAGE_ADMIN_SECRET");
        Infra.temporalPort();                       // started before the one that needs it
        service.start();
    }

    @AfterAll
    static void stop() {
        service.stop();
    }

    /** A film's rate, a keyframe every 10 s: every picture is there once, in order, and the sound is as long. */
    @Test
    void everyPictureOnceWhateverTheSourcesKeyframesAre() throws Exception {
        var id = upload(Films.make("film-rate.mp4", "-f", "lavfi", "-i", "testsrc2=s=1280x720:r=24000/1001:d=21",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=21", "-c:v", "libx264", "-preset",
                "ultrafast", "-g", "240", "-keyint_min", "240", "-sc_threshold", "0", "-pix_fmt", "yuv420p", "-c:a", "aac"));
        posted(id);

        var report = post.drafts.get(id.toString()).report;
        assertThat(pieces(id)).isEqualTo("{\"total\":18,\"done\":18,\"tries\":18}");       // 5 x 4.004 s, and 1 s
        for (var quality : List.of("720p", "480p", "240p")) {
            var times = pictureTimes(id, quality, 6);
            assertThat(times).as(quality).hasSize(504);                             // 21 s x 23.976
            for (int i = 0; i < times.size(); i++) {
                assertThat(times.get(i) - times.getFirst()).as("picture %s of %s", i, quality)
                        .isCloseTo(i * 1001 / 24000.0, within(0.001));
            }
        }
        assertThat(soundSeconds(id)).isCloseTo(report.path("video").path("seconds").asDouble(), within(0.05));
    }

    /**
     * Nothing moves after 0:08, and the talk goes on to 0:20: the last picture is held, in pieces like any others. At more than
     * 30 a second it may be shown for less than one picture of the video, and half a picture away from one.
     */
    @ParameterizedTest
    @CsvSource({"25, 200, 25", "60, 481, 30", "60, 480, 30", "120, 961, 30"})
    void aPictureThatStandsStillIsShownUntilTheEnd(int rate, int count, int published) throws Exception {
        var id = upload(Films.make("still-from-" + count + "-at-" + rate + ".mp4", "-f", "lavfi", "-i",
                "testsrc2=s=640x360:r=" + rate + ":d=20", "-f", "lavfi", "-i",
                "sine=frequency=440:sample_rate=48000:duration=20", "-vf", "select='lt(n," + count + ")'", "-fps_mode", "vfr",
                "-map", "0:v", "-map", "1:a", "-pix_fmt", "yuv420p", "-c:a", "aac"));
        posted(id);

        assertThat(post.drafts.get(id.toString()).report.path("video").path("seconds").asDouble()).isCloseTo(20, within(0.05));
        for (var quality : List.of("480p", "240p")) {
            var times = pictureTimes(id, quality, 5);
            assertThat(times.size()).as(quality).isBetween(20 * published, 20 * published + 1);
            for (int i = 0; i < times.size(); i++) {
                assertThat(times.get(i) - times.getFirst()).isCloseTo(i / (double) published, within(0.001));
            }
        }
        assertThat(soundSeconds(id)).isCloseTo(20, within(0.1));
        int last = (int) Math.round((count - 1.0) / rate * published - 1 / 16.0);
        var pictures = pictures(id, "480p", 5);
        assertThat(new HashSet<>(pictures.subList(0, 150)).size()).as("moving").isGreaterThan(140);
        assertThat(pictures.subList(last + 6, 20 * published)).as("the last one, not black and not another").allSatisfy(p ->
                assertThat(difference(p, pictures.get(last))).isLessThan(2));
        assertThat(difference(pictures.get(100), pictures.get(last))).as("what another one would give").isGreaterThan(3);
    }

    /** Each picture, very small, as its points' brightness. */
    private static List<String> pictures(UUID id, String quality, int pieces) throws Exception {
        pictureTimes(id, quality, pieces);                                        // which puts the file together
        var process = new ProcessBuilder(Films.tool("ffmpeg"), "-v", "error", "-nostdin", "-i",
                "build/films/" + id + "-" + quality + ".mp4", "-vf", "scale=32:18,format=gray", "-fps_mode", "passthrough",
                "-f", "rawvideo", "-").redirectError(ProcessBuilder.Redirect.INHERIT).start();
        var all = process.getInputStream().readAllBytes();
        var pictures = new ArrayList<String>();
        for (int at = 0; at < all.length; at += 32 * 18) {
            pictures.add(new String(all, at, 32 * 18, StandardCharsets.ISO_8859_1));
        }
        return pictures;
    }

    /** On average, of 256 steps. */
    private static double difference(String one, String other) {
        return IntStream.range(0, one.length()).map(i -> Math.abs(one.charAt(i) - other.charAt(i))).average()
                .orElseThrow();
    }

    /** One keyframe in 25 s, upright, no sound: cut every 4 s all the same. */
    @Test
    void aSourceWithOneKeyframeIsCutEveryFourSecondsToo() throws Exception {
        var id = upload(Films.make("one-keyframe.mp4", "-f", "lavfi", "-i", "testsrc2=s=720x1280:r=25:d=25", "-c:v", "libx264",
                "-preset", "ultrafast", "-g", "9999", "-keyint_min", "9999", "-sc_threshold", "0", "-pix_fmt", "yuv420p"));
        posted(id);

        var report = post.drafts.get(id.toString()).report;
        assertThat(report.path("video").path("qualities").toString()).contains("\"width\":720,\"height\":1280");
        assertThat(report.path("video").path("sound").asBoolean()).isFalse();
        assertThat(pieces(id)).isEqualTo("{\"total\":21,\"done\":21,\"tries\":21}");
        assertThat(pictureTimes(id, "240p", 7)).hasSize(625);
        assertThat(admin.listObjectsV2(b -> b.bucket("halfstop").prefix("media/" + id + "/sound/")).contents()).isEmpty();
        assertThat(service.log()).doesNotContain("\"ERROR\"");
    }

    @Test
    void ffmpegRunsWithNothingToKnowAndLittleToUse() {
        posted(upload(Films.film("640x360", 2)));
        var seen = service.run("cat /work/limits");
        assertThat(seen).containsPattern("Max data size +500000000 +500000000").containsPattern("Max cpu time +60 +65")
                .containsPattern("Max file size +20000000 +20000000").containsPattern("Max open files +64 +64")
                .containsPattern("Max core file size +0 +0").containsPattern("(?m)^1000$").containsPattern("(?m)^environment: *$");
        posted(upload("photo", PHOTO));
        assertThat(service.run("cat /work/photo-limits")).containsPattern("Max data size +500000000 +500000000")
                .containsPattern("Max cpu time +15 +20").containsPattern("Max file size +40000000 +40000000")
                .containsPattern("Max open files +64 +64").containsPattern("(?m)^1000$").containsPattern("(?m)^environment: *$");
        assertThat(service.run("id -u")).isEqualTo("1001");
        assertThat(service.run("touch /app/x")).contains("Read-only file system");
        assertThat(service.run("grep CapEff /proc/1/status")).endsWith("0000000000000000");
    }

    /** An empty environment of its own isn't enough: it runs as the same user as the service, whose environment is a file to that user. */
    @Test
    void ffmpegCantReadTheServicesSecrets() {
        posted(upload("photo", PHOTO));
        assertThat(service.run("cat /work/parents-secrets | tr '\\0' ' '")).doesNotContain("TOKEN", "SECRET", "test-").isEmpty();
        assertThat(service.run("cat /work/parents-no")).contains("/environ: Permission denied", "/maps: Permission denied");
        assertThat(service.run("tr '\\0' ' ' < /proc/self/environ")).as("what it would have found").contains(Compose.secret("PROCESSING_TO_POST_TOKEN"));
    }

    /** One of the limits ends it: a refusal like any other, in our words. */
    @Test
    void whatUsesMoreThanItMayIsRefused() {
        service.run("touch /work/write-too-much");
        try {
            var id = upload(Films.film("320x180", 3));
            assertThat(refusal(id)).isEqualTo("too-demanding");
            until().until(() -> published(id) == 0);                  // it is said first, and removed then
            assertThat(service.piecesStarted().stream().filter(p -> p.equals("320:180 0"))).as("three tries").hasSize(3);
        } finally {
            service.run("mv /work/write-too-much /work/enough");
        }
    }

    /**
     * These decode, and then there is no memory left for the threads that write the files: ffmpeg can't start one, which sounds as if the
     * machine were short of them. Each is tried once, in the one slot that all photos share.
     */
    @Test
    void aPhotoThatLeavesNoMemoryForThreadsIsTooDemanding() {
        int startedBefore = photosStarted();
        for (int height : List.of(5744, 5776, 5808)) {
            assertThat(refusal(upload("photo", Photos.fineProgressive(7616, height)))).as("7616 x %s", height).isEqualTo("too-demanding");
        }
        assertThat(photosStarted()).isEqualTo(startedBefore + 3);
        assertThat(service.log()).as("else this test is about something else").contains("pthread_create() failed");
        posted(upload("photo", PHOTO));
    }

    /** As above, but ffmpeg is in the middle of something and only stops at the fourth signal, with another number. */
    @Test
    void whatCantStopWhenItsCpuTimeIsUpIsRefusedForThatToo() {
        assertThat(refusal(upload(Films.film("288x162", 3)))).isEqualTo("too-demanding");
        assertThat(service.log()).contains("ended with 123: Received > 3 system signals, hard exiting");
        assertThat(service.piecesStarted().stream().filter(p -> p.equals("288:162 0"))).as("three tries").hasSize(3);
    }

    /** Killed twice it is made all the same; every time, it is the file that asks for too much. */
    @Test
    void whatIsKilledIsTriedAgainButNotForEver() {
        var twice = upload(Films.film("192x108", 3));
        var always = upload(Films.film("160x90", 3));
        posted(twice);
        assertThat(pieces(twice))
                .isEqualTo("{\"total\":1,\"done\":1,\"tries\":3}");
        assertThat(refusal(always)).isEqualTo("too-demanding");
        assertThat(service.piecesStarted().stream().filter(p -> p.equals("160:90 0"))).as("five tries").hasSize(5);
    }

    /** A full disk, with and without a word about it. */
    @Test
    void whatGoesWrongOnOurSideRefusesNobody() throws Exception {
        service.run("touch /work/trouble");
        var ids = new ArrayList<UUID>();
        try {
            for (var size : List.of("300x168", "256x144")) {
                ids.add(upload(Films.film(size, 3)));
            }
            ids.forEach(id -> until().until(() -> {
                assertThat(post.drafts.get(id.toString()).status).isEqualTo("processing");
                return steps(id).path("pieces").path("tries").asInt() > 3;
            }));
        } finally {
            service.run("mv /work/trouble /work/no-trouble");
        }
        for (var id : ids) {
            posted(id);
            assertThat(read(id, "240p/00000.m4s").length).as("a whole piece").isGreaterThan(8 * 1024);
        }
    }

    /** J7.1, with every start of ffmpeg counted. */
    @Test
    void aKilledWorkerCostsWhatWasRunningAndNoMore() throws Exception {
        int startedBefore = service.piecesStarted().size();
        service.run("echo " + (startedBefore + 2) + " > /work/hold");
        var id = upload(Films.film("1280x720", 16));
        try {
            until().until(() -> service.run("wc -l < /work/held.log").equals("1") && steps(id).path("pieces").path("done").asInt() == 2);
            var before = steps(id).path("pieces");
            int done = before.path("done").asInt();
            assertThat(before.path("tries").asInt()).isEqualTo(done + 1);

            service.kill();
            service.startAgain();
            assertThat(service.log()).contains("emptied the work folder: 1 tasks were cut short");
            // For some seconds Temporal still asks the worker that is gone, and that is a 503: the page asks again, and so does this.
            until().until(() -> steps(id).has("pieces"));
            assertThat(steps(id).path("pieces").path("done").asInt()).as("answered by an instance that did none of it").isEqualTo(done);
        } finally {
            service.run("mv /work/hold /work/go");
        }
        posted(id);

        assertThat(pieces(id)).isEqualTo("{\"total\":12,\"done\":12,\"tries\":13}");
        assertThat(steps(id).path("facts").toString()).contains("12 pieces, 13 tries: one was running when a worker died");
        assertThat(service.piecesStarted().size() - startedBefore).as("every start of ffmpeg is one of the tries").isEqualTo(13);
        assertThat(post.drafts.get(id.toString()).calls).containsExactly("start", "ready");
        assertThat(pictureTimes(id, "240p", 4)).hasSize(400);
    }

    /** The same for a photo: done again from the start, by the next worker, and posted once. */
    @Test
    void aWorkerKilledInTheMiddleOfAPhoto() {
        int startedBefore = photosStarted();
        service.run("touch /work/hold-photo");
        UUID id;
        try {
            id = upload("photo", PHOTO);
            until().until(() -> photosStarted() == startedBefore + 1);
            assertThat(steps(id).path("step").asString()).isEqualTo("making");
            service.kill();
            service.startAgain();
        } finally {
            service.run("mv /work/hold-photo /work/go");
        }
        posted(id);
        assertThat(photosStarted()).isEqualTo(startedBefore + 2);
        assertThat(post.drafts.get(id.toString()).calls).containsExactly("start", "ready");
        assertThat(published(id)).isEqualTo(6);
    }

    private static int photosStarted() {
        return (int) service.run("cat /work/photos.log 2>/dev/null").lines().count();
    }

    /** J8.1, as it says, and the good photo after them. */
    @Test
    void photosThatArentWhatTheyClaim() {
        int startedBefore = photosStarted();
        var text = upload("photo", "Only a text, named photo.jpg.\n".repeat(500).getBytes(StandardCharsets.UTF_8));
        var enormous = Photos.enormous(20_000, 20_000);
        assertThat(enormous.length).as("well under 8 MB").isLessThan(2_000_000);
        var bomb = upload("photo", enormous);
        var good = upload("photo", PHOTO);
        assertThat(refusal(text)).isEqualTo("not-a-photo");
        assertThat(refusal(bomb)).isEqualTo("picture-too-large");
        posted(good);
        assertThat(photosStarted()).as("ffmpeg saw only the good one").isEqualTo(startedBefore + 1);
        until().until(() -> published(text) == 0);
        until().until(() -> published(bomb) == 0);
    }

    private static int published(UUID id) {
        return admin.listObjectsV2(b -> b.bucket("halfstop").prefix("media/" + id + "/")).contents().size();
    }

    /** What the page is told at the end. */
    private static String pieces(UUID id) {
        until().until(() -> steps(id).path("step").asString().equals("finished"));
        return steps(id).path("pieces").toString();
    }

    /** J8, and more of its kind. */
    @Test
    void hostileFilesAreRefusedAndOpenNothing() throws IOException {
        var address = "http://host.testcontainers.internal:" + post.port() + "/internal/from-";
        service.run("echo secret > /work/secret.ts; touch -a -d '2020-01-01' /work/secret.ts");
        var files = new LinkedHashMap<Path, String>();
        files.put(Films.text("text.mp4", "Only a text.\n".repeat(500)), "not-a-video");
        files.put(Films.text("playlist.mp4", "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\nfile:///work/secret.ts\n#EXTINF:4,\n"
                + address + "playlist.ts\n#EXT-X-ENDLIST\n"), "not-a-video");
        files.put(Films.text("concat.mp4", "ffconcat version 1.0\nfile '/work/secret.ts'\nfile '" + address + "concat.ts'\n"),
                "not-a-video");
        files.put(Films.text("dash.mp4", "<?xml version=\"1.0\"?><MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"static\" "
                + "mediaPresentationDuration=\"PT4S\" profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\"><Period>"
                + "<AdaptationSet mimeType=\"video/mp4\"><Representation id=\"1\" bandwidth=\"1\"><BaseURL>" + address
                + "dash.mp4</BaseURL></Representation></AdaptationSet></Period></MPD>"), "not-a-video");
        files.put(Films.make("picture.mp4", "-f", "lavfi", "-i", "testsrc2=s=4000x3000", "-frames:v", "1", "-f", "mjpeg"),
                "not-a-video");
        files.put(Films.make("three-minutes.mp4", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=1:d=180", "-c:v", "libx264",
                "-preset", "ultrafast", "-pix_fmt", "yuv420p"), "too-long");
        files.put(Films.make("large.mp4", "-f", "lavfi", "-i", "testsrc2=s=4000x3000:r=5:d=1", "-c:v", "libx264",
                "-preset", "ultrafast", "-pix_fmt", "yuv420p"), "picture-too-large");
        files.put(Films.make("sound-only.mp4", "-f", "lavfi", "-i", "sine=duration=3", "-c:a", "aac"), "no-picture");
        files.put(grows(), "damaged");
        var whole = Files.readAllBytes(Films.make("index-first.mp4", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=25:d=20", "-f",
                "lavfi", "-i", "sine=d=20", "-pix_fmt", "yuv420p", "-c:a", "aac", "-movflags", "+faststart"));
        files.put(Files.write(Path.of("build/films/cut-off.mp4").toAbsolutePath(), Arrays.copyOf(whole, whole.length / 2)),
                "damaged");

        var ids = new LinkedHashMap<UUID, String>();
        files.forEach((file, reason) -> ids.put(upload(file), reason));
        ids.forEach((id, reason) -> {
            assertThat(refusal(id)).isEqualTo(reason);
            assertThat(post.drafts.get(id.toString()).report.toString()).doesNotContain("/work", "Invalid", "ffmpeg");
            until().until(() -> published(id) == 0);                  // it is said first, and removed then
            until().until(() -> admin.listObjectsV2(b -> b.bucket("halfstop").prefix("work/" + id + "/")).contents().isEmpty());
        });

        assertThat(post.strangers).as("nobody asked for the addresses in them").isEmpty();
        assertThat(service.run("stat -c %x /work/secret.ts")).as("nobody read the file named in them").startsWith("2020-01-01");
        // Both can be seen: else the two lines above would say nothing.
        RestClient.create().get().uri("http://127.0.0.1:" + post.port() + "/internal/from-test.ts").retrieve()
                .onStatus(s -> true, (request, response) -> { }).toBodilessEntity();
        assertThat(post.strangers).containsExactly("/internal/from-test.ts");
        post.strangers.clear();
        service.run("cat /work/secret.ts");
        assertThat(service.run("stat -c %x /work/secret.ts")).doesNotStartWith("2020-01-01");
    }

    /** Begins as 1280x720 and goes on as 3840x2160, in one MPEG-TS stream. */
    private static Path grows() throws IOException {
        var all = new ByteArrayOutputStream();
        int from = 0;
        for (var size : List.of("1280x720", "3840x2160")) {
            all.write(Files.readAllBytes(Films.make("grows-" + size + ".ts", "-f", "lavfi", "-i", "testsrc2=s=" + size
                    + ":r=25:d=4", "-c:v", "libx264", "-preset", "ultrafast", "-g", "50", "-pix_fmt", "yuv420p",
                    "-output_ts_offset", Integer.toString(from), "-f", "mpegts")));
            from += 4;
        }
        return Files.write(Path.of("build/films/grows.mp4").toAbsolutePath(), all.toByteArray());
    }

    private static ConditionFactory until() {
        return Awaitility.await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofMillis(200)).ignoreExceptions();
    }

    private static UUID upload(Path film) {
        try {
            return upload("video", Files.readAllBytes(film));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static UUID upload(String kind, byte[] file) {
        var id = UUID.randomUUID();
        post.upload(id, kind);
        uploads.putObject(b -> b.bucket("halfstop").key("uploads/" + id), RequestBody.fromBytes(file));
        return id;
    }

    private static void posted(UUID id) {
        until().failFast(() -> post.drafts.get(id.toString()).status.equals("refused"))
                .until(() -> post.drafts.get(id.toString()).status.equals("posted"));
    }

    private static String refusal(UUID id) {
        until().until(() -> post.drafts.get(id.toString()).status.equals("refused"));
        return post.drafts.get(id.toString()).report.path("reason").asString();
    }

    private static JsonNode steps(UUID id) {
        return JSON.readTree(service.steps(id));
    }

    /** When each picture of a quality is shown, over all its pieces as a player would put them together. */
    private static List<Double> pictureTimes(UUID id, String quality, int pieces) throws Exception {
        var all = new ByteArrayOutputStream();
        all.write(read(id, quality + "/init.mp4"));
        var sizes = new HashSet<Integer>();
        for (int i = 0; i < pieces; i++) {
            var piece = read(id, quality + "/0000" + i + ".m4s");
            sizes.add(piece.length);
            all.write(piece);
        }
        assertThat(sizes).as("different pieces").hasSizeGreaterThan(1);
        var file = Files.write(Path.of("build/films/" + id + "-" + quality + ".mp4"), all.toByteArray());
        var process = new ProcessBuilder(Films.tool("ffprobe"), "-v", "error", "-select_streams", "v:0", "-show_entries",
                "packet=pts_time", "-of", "csv=p=0", file.toString()).redirectErrorStream(true).start();
        return new String(process.getInputStream().readAllBytes()).lines()
                .map(l -> Double.parseDouble(l.replace(",", ""))).sorted().toList();
    }

    private static double soundSeconds(UUID id) {
        return new String(read(id, "sound/index.m3u8")).lines().filter(l -> l.startsWith("#EXTINF:"))
                .mapToDouble(l -> Double.parseDouble(l.substring(8).replace(",", ""))).sum();
    }

    private static byte[] read(UUID id, String file) {
        return admin.getObjectAsBytes(b -> b.bucket("halfstop").key("media/" + id + "/" + file)).asByteArray();
    }
}
