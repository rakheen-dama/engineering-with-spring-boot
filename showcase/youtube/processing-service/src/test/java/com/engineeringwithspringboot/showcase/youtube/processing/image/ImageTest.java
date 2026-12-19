package com.engineeringwithspringboot.showcase.youtube.processing.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.showcase.youtube.processing.support.Compose;
import com.engineeringwithspringboot.showcase.youtube.processing.support.FakeVideoService;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Films;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Infra;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
    private static FakeVideoService video;
    private static ServiceContainer service;
    private static S3Client uploads;
    private static S3Client admin;

    @BeforeAll
    static void start() {
        video = new FakeVideoService(Compose.secret("PROCESSING_TO_VIDEO_TOKEN"));
        service = new ServiceContainer(video);
        uploads = Infra.storageAs("video-service", "VIDEO_STORAGE_SECRET");
        admin = Infra.storageAs("storage-admin", "STORAGE_ADMIN_SECRET");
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
        ready(id);

        var report = video.clips.get(id.toString()).report;
        assertThat(report.path("processing").path("pieces").toString()).isEqualTo("{\"total\":18,\"done\":18,\"tries\":18}");       // 5 x 4.004 s, and 1 s
        for (var quality : List.of("720p", "480p", "240p")) {
            var times = pictureTimes(id, quality, 6);
            assertThat(times).as(quality).hasSize(504);                             // 21 s x 23.976
            for (int i = 0; i < times.size(); i++) {
                assertThat(times.get(i) - times.getFirst()).as("picture %s of %s", i, quality)
                        .isCloseTo(i * 1001 / 24000.0, within(0.001));
            }
        }
        assertThat(soundSeconds(id)).isCloseTo(report.path("lengthSeconds").asDouble(), within(0.05));
    }

    /**
     * Nothing moves after 0:08, and the talk goes on to 0:20: the last picture is held, in pieces like any others. At more than
     * 30 a second it may be shown for less than one picture of the clip, and half a picture away from one.
     */
    @ParameterizedTest
    @CsvSource({"25, 200, 25", "60, 481, 30", "60, 480, 30", "120, 961, 30"})
    void aPictureThatStandsStillIsShownUntilTheEnd(int rate, int count, int published) throws Exception {
        var id = upload(Films.make("still-from-" + count + "-at-" + rate + ".mp4", "-f", "lavfi", "-i",
                "testsrc2=s=640x360:r=" + rate + ":d=20", "-f", "lavfi", "-i",
                "sine=frequency=440:sample_rate=48000:duration=20", "-vf", "select='lt(n," + count + ")'", "-fps_mode", "vfr",
                "-map", "0:v", "-map", "1:a", "-pix_fmt", "yuv420p", "-c:a", "aac"));
        ready(id);

        assertThat(video.clips.get(id.toString()).report.path("lengthSeconds").asDouble()).isCloseTo(20, within(0.05));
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
        ready(id);

        var report = video.clips.get(id.toString()).report;
        assertThat(report.path("qualities").toString()).contains("\"width\":720,\"height\":1280");
        assertThat(report.path("sound").asBoolean()).isFalse();
        assertThat(report.path("processing").path("pieces").path("total").asInt()).isEqualTo(7 * 3);
        assertThat(pictureTimes(id, "240p", 7)).hasSize(625);
        assertThat(admin.listObjectsV2(b -> b.bucket("clips").prefix("media/" + id + "/sound/")).contents()).isEmpty();
        assertThat(service.log()).doesNotContain("\"ERROR\"");
    }

    @Test
    void ffmpegRunsWithNothingToKnowAndLittleToUse() {
        ready(upload(Films.film("640x360", 2)));
        var seen = service.run("cat /work/limits");
        assertThat(seen).containsPattern("Max data size +500000000 +500000000").containsPattern("Max cpu time +60 +65")
                .containsPattern("Max file size +20000000 +20000000").containsPattern("Max open files +64 +64")
                .containsPattern("Max core file size +0 +0").containsPattern("(?m)^1000$").containsPattern("(?m)^environment: *$");
        assertThat(service.run("id -u")).isEqualTo("1001");
        assertThat(service.run("touch /app/x")).contains("Read-only file system");
        assertThat(service.run("grep CapEff /proc/1/status")).endsWith("0000000000000000");
    }

    /** One of the limits ends it: a refusal like any other, in our words. */
    @Test
    void whatUsesMoreThanItMayIsRefused() {
        service.run("touch /work/write-too-much");
        try {
            var id = upload(Films.film("320x180", 3));
            assertThat(refusal(id)).isEqualTo("too-demanding");
            assertThat(admin.listObjectsV2(b -> b.bucket("clips").prefix("media/" + id + "/")).contents()).isEmpty();
            assertThat(service.piecesStarted().stream().filter(p -> p.equals("320:180 0"))).as("three tries").hasSize(3);
        } finally {
            service.run("mv /work/write-too-much /work/enough");
        }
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
        ready(twice);
        assertThat(video.clips.get(twice.toString()).report.path("processing").path("pieces").toString())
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
                assertThat(video.clips.get(id.toString()).status).isEqualTo("processing");
                return steps(id).path("pieces").path("tries").asInt() > 3;
            }));
        } finally {
            service.run("mv /work/trouble /work/no-trouble");
        }
        for (var id : ids) {
            ready(id);
            assertThat(read(id, "240p/00000.m4s").length).as("a whole piece").isGreaterThan(8 * 1024);
        }
    }

    /** J6, with every start of ffmpeg counted. */
    @Test
    void aKilledWorkerCostsWhatWasRunningAndNoMore() {
        int startedBefore = service.piecesStarted().size();
        var id = upload(Films.film("1280x720", 16));
        Awaitility.await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(50)).ignoreExceptions()
                .until(() -> steps(id).path("pieces").path("done").asInt() >= 1);
        service.run("touch /work/hold");
        try {
            until().until(() -> service.run("wc -l < /work/held.log").equals("3"));
            var before = steps(id);
            int done = before.path("pieces").path("done").asInt();
            assertThat(before.path("pieces").path("tries").asInt()).isEqualTo(done + 3);

            service.kill();
            service.startAgain();
            assertThat(service.log()).contains("emptied the work folder: 3 tasks were cut short");
            var after = steps(id);
            assertThat(after.path("pieces").path("done").asInt()).as("answered by an instance that did none of it").isEqualTo(done);
            assertThat(after.path("steps").get(2).toString()).isEqualTo(before.path("steps").get(2).toString());
        } finally {
            service.run("mv /work/hold /work/go");
        }
        ready(id);

        var pieces = video.clips.get(id.toString()).report.path("processing").path("pieces");
        assertThat(pieces.toString()).isEqualTo("{\"total\":12,\"done\":12,\"tries\":15}");
        assertThat(steps(id).path("facts").toString()).contains("12 pieces, 15 tries: 3 were running when a worker died");
        assertThat(service.piecesStarted().size() - startedBefore).as("every start of ffmpeg is one of the tries").isEqualTo(15);
        assertThat(video.clips.get(id.toString()).calls).containsExactly("start", "published");
    }

    /** J8, and more of its kind. */
    @Test
    void hostileFilesAreRefusedAndOpenNothing() throws IOException {
        var address = "http://host.testcontainers.internal:" + video.port() + "/internal/from-";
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
        files.put(Films.make("eleven-minutes.mp4", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=1:d=660", "-c:v", "libx264",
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
            assertThat(video.clips.get(id.toString()).report.toString()).doesNotContain("/work", "Invalid", "ffmpeg");
            assertThat(admin.listObjectsV2(b -> b.bucket("clips").prefix("media/" + id + "/")).contents()).isEmpty();
            assertThat(admin.listObjectsV2(b -> b.bucket("clips").prefix("work/" + id + "/")).contents()).isEmpty();
        });

        assertThat(video.strangers).as("nobody asked for the addresses in them").isEmpty();
        assertThat(service.run("stat -c %x /work/secret.ts")).as("nobody read the file named in them").startsWith("2020-01-01");
        // Both can be seen: else the two lines above would say nothing.
        RestClient.create().get().uri("http://127.0.0.1:" + video.port() + "/internal/from-test.ts").retrieve()
                .onStatus(s -> true, (request, response) -> { }).toBodilessEntity();
        assertThat(video.strangers).containsExactly("/internal/from-test.ts");
        video.strangers.clear();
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
        var id = UUID.randomUUID();
        video.upload(id);
        uploads.putObject(b -> b.bucket("clips").key("uploads/" + id), film);
        return id;
    }

    private static void ready(UUID id) {
        until().failFast(() -> video.clips.get(id.toString()).status.equals("refused"))
                .until(() -> video.clips.get(id.toString()).status.equals("ready"));
    }

    private static String refusal(UUID id) {
        until().until(() -> video.clips.get(id.toString()).status.equals("refused"));
        return video.clips.get(id.toString()).report.path("reason").asString();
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
        return admin.getObjectAsBytes(b -> b.bucket("clips").key("media/" + id + "/" + file)).asByteArray();
    }
}
