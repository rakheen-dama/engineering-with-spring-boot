package com.engineeringwithspringboot.showcase.instagram.processing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.engineeringwithspringboot.showcase.instagram.processing.draft.Queues;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Compose;
import com.engineeringwithspringboot.showcase.instagram.processing.support.FakePostService;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Films;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Gate;
import com.engineeringwithspringboot.showcase.instagram.processing.support.ImageTools;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Infra;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Photos;
import com.engineeringwithspringboot.showcase.instagram.processing.support.StorageEvent;
import io.grpc.StatusRuntimeException;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.workflowservice.v1.DeleteWorkflowExecutionRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.api.workflowservice.v1.ListWorkflowExecutionsRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;
import tools.jackson.databind.json.JsonMapper;

/**
 * The service with a real Temporal, real storage under its own key, and the image's ffmpeg; post-service is made from the
 * contract. Waits that take long in the app (the pause between two tries, the question for waiting drafts) are short here.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=processing-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false", "LOG_FORMAT=", "RETRY_PAUSE_MAX=200ms", "processing.ask-every=1s",
        "MAX_VIDEO_LENGTH=90s"})
@ExtendWith(OutputCaptureExtension.class)
class ServiceTest {

    private static final String GATEWAY = Compose.secret("GATEWAY_TO_PROCESSING_TOKEN");
    private static final String STORAGE = Compose.secret("STORAGE_EVENTS_TOKEN");
    private static final String BUCKET = "halfstop";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path WORK = ImageTools.BUILD.resolve("work-" + ProcessHandle.current().pid());
    private static final FakePostService POST = new FakePostService(Compose.secret("PROCESSING_TO_POST_TOKEN"));
    private static final Gate STORAGE_GATE = new Gate(Infra.storagePort());
    private static final Gate TEMPORAL_GATE = new Gate(Infra.temporalPort());
    private static S3Client uploads;
    private static S3Client admin;
    private static WorkflowServiceStubs temporal;

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws IOException {
        Files.createDirectories(WORK.resolve("instance-killed/task-1"));
        Files.writeString(WORK.resolve("instance-killed/task-1/source"), "200 MB");
        var tools = ImageTools.settings(WORK);
        Map.ofEntries(Map.entry("TEMPORAL_ADDRESS", "127.0.0.1:" + TEMPORAL_GATE.port()),
                Map.entry("STORAGE_URL", "http://127.0.0.1:" + STORAGE_GATE.port()),
                Map.entry("POST_URL", "http://127.0.0.1:" + POST.port()),
                Map.entry("PROCESSING_STORAGE_SECRET", Compose.secret("PROCESSING_STORAGE_SECRET")),
                Map.entry("PROCESSING_TO_POST_TOKEN", Compose.secret("PROCESSING_TO_POST_TOKEN")),
                Map.entry("GATEWAY_TO_PROCESSING_TOKEN", GATEWAY), Map.entry("STORAGE_EVENTS_TOKEN", STORAGE),
                Map.entry("FFMPEG", tools.ffmpeg()), Map.entry("FFPROBE", tools.ffprobe()), Map.entry("PRLIMIT", tools.prlimit()),
                Map.entry("CHOOM", tools.choom()), Map.entry("WORK_DIR", WORK.toString()))
                .forEach((name, value) -> registry.add(name, () -> value));
    }

    @BeforeAll
    static void connect() {
        uploads = Infra.storageAs("post-service", "POST_STORAGE_SECRET");
        admin = Infra.storageAs("storage-admin", "STORAGE_ADMIN_SECRET");
        temporal = WorkflowServiceStubs.newServiceStubs(
                WorkflowServiceStubsOptions.newBuilder().setTarget(Infra.temporalAddress()).build());
    }

    @AfterEach
    void everythingIsBack() {
        ImageTools.letGo();
        POST.away = false;
        POST.waiting.clear();
        STORAGE_GATE.open();
        TEMPORAL_GATE.open();
    }

    @AfterAll
    static void close() {
        uploads.close();
        admin.close();
        temporal.shutdownNow();
    }

    private static byte[] photo() {
        return Photos.jpeg(Photos.written(Photos.stored(Photos.upright(900, 600), 6), "jpg"), 6);
    }

    @Test
    void aPhotoBecomesAPost() throws IOException {
        var id = upload("photo", photo());
        assertThat(announce(id, Instant.now().minusSeconds(5))).isEqualTo(204);
        posted(id);

        var draft = POST.drafts.get(id.toString());
        assertThat(draft.calls).containsExactly("start", "ready");
        assertThat(draft.report.path("width").asInt() + "x" + draft.report.path("height").asInt()).isEqualTo("900x600");
        assertThat(draft.report.path("video").isNull()).isTrue();
        var files = files("media/" + id + "/");
        assertThat(files.keySet()).containsExactlyInAnyOrder("320.webp", "320.jpg", "640.webp", "640.jpg", "900.webp", "900.jpg");
        assertThat(files.keySet()).as("what it says is there").containsAll(
                draft.report.path("pictures").valueStream().flatMap(p -> Stream.of(p.path("webp").asString(), p.path("jpeg").asString())).toList());
        assertThat(files.keySet()).allSatisfy(file -> {
            var head = admin.headObject(b -> b.bucket(BUCKET).key("media/" + id + "/" + file));
            assertThat(head.contentType()).isEqualTo(file.endsWith(".webp") ? "image/webp" : "image/jpeg");
            assertThat(head.cacheControl()).isEqualTo("public, max-age=31536000, immutable");
            assertThat(new String(read("media/" + id + "/" + file), StandardCharsets.ISO_8859_1)).doesNotContain("Exif", "GPS", Photos.SECRET);
        });

        until().until(() -> !result(id).isEmpty());
        assertThat(result(id)).isEqualTo("{\"outcome\":\"posted\",\"postId\":\"" + draft.postId + "\"}");
        assertThat(read("uploads/" + id)).as("the original is kept").isEqualTo(photo());
        assertThat(JSON.readTree(steps(id, "ben").getBody()).path("step").asString()).isEqualTo("finished");
        assertThat(JSON.readTree(steps(id, "ben").getBody()).path("pieces").isNull()).isTrue();
        assertThat(facts(id)).contains("Storage announced the file 5.");
        assertThat(steps(id, "ana").getStatusCode().value()).as("somebody else's").isEqualTo(404);
        assertThat(steps(id, null).getStatusCode().value()).isEqualTo(400);
        assertThat(steps(UUID.randomUUID(), "ben").getBody()).contains("\"code\":\"not-found\"");
        nothingIsLeftOnItsOwnDisk();
    }

    private static void nothingIsLeftOnItsOwnDisk() throws IOException {
        try (var all = Files.walk(WORK)) {
            assertThat(all.filter(f -> f.getFileName().toString().startsWith("task-"))).isEmpty();
        }
    }

    @Test
    void aVideoBecomesAPost() throws IOException {
        var id = upload("video", film("640x360", 9));
        assertThat(announce(id, Instant.now())).isEqualTo(204);
        posted(id);

        var media = POST.drafts.get(id.toString()).report;
        assertThat(media.path("video").path("seconds").asDouble()).isEqualTo(9.0);
        assertThat(media.path("video").path("sound").asBoolean()).isTrue();
        var files = files("media/" + id + "/");
        assertThat(files.keySet()).containsExactlyInAnyOrderElementsOf(expected(3, List.of("480p", "240p"), List.of(320, 640)));
        assertThat(Map.of("master.m3u8", "application/vnd.apple.mpegurl", "480p/00000.m4s", "video/mp4",
                "sound/00000.m4s", "audio/mp4", "640.jpg", "image/jpeg")).allSatisfy((file, type) ->
                assertThat(admin.headObject(b -> b.bucket(BUCKET).key("media/" + id + "/" + file)).contentType()).as(file).isEqualTo(type));
        assertThat(files.keySet()).allSatisfy(file -> assertThat(new String(read("media/" + id + "/" + file), StandardCharsets.ISO_8859_1))
                .as("unsigned").doesNotContain("Lavc", "Lavf", "x264 - core", "udta"));
        var last = files.get("master.m3u8").lastModified();
        assertThat(files.values()).as("the playlist that names them is the last").allSatisfy(f ->
                assertThat(f.lastModified()).isBeforeOrEqualTo(last));

        until().until(() -> files("work/" + id + "/").isEmpty());
        assertThat(files("uploads/" + id)).as("the original is kept").hasSize(1);
        assertThat(JSON.readTree(steps(id, "ben").getBody()).path("pieces").toString()).isEqualTo("{\"total\":6,\"done\":6,\"tries\":6}");
        nothingIsLeftOnItsOwnDisk();
    }

    @Test
    void whatCantBeReadIsAnswered204AndStartsNothing() {
        int before = runs(null);
        var event = StorageEvent.of(UUID.randomUUID(), Instant.now());
        for (var body : List.of("", "not json", "[]", "{}", "{\"Records\":[]}", "{\"Records\":[{}]}", "{\"Records\":7}",
                event.replace("uploads%2F", "media%2F"), event.replace("uploads%2F", "uploads%2F..%2F"),
                event.replace("uploads%2F", "uploads%ZZ"), event.replace("\"name\": \"halfstop\"", "\"name\": \"other\""),
                event.replace("ObjectCreated", "ObjectRemoved"))) {
            assertThat(post(body, STORAGE, MediaType.APPLICATION_JSON)).as(body).isEqualTo(204);
        }
        assertThat(post(event, STORAGE, MediaType.TEXT_PLAIN)).as("the type doesn't matter").isEqualTo(204);
        assertThat(post(event, "somebody-elses-token", MediaType.APPLICATION_JSON)).isEqualTo(401);
        assertThat(post(event, GATEWAY, MediaType.APPLICATION_JSON)).isEqualTo(403);
        until().until(() -> runs(null) == before + 1);       // the text/plain one is a real event, about a draft nobody knows
    }

    /** The file of a draft that nobody knows, or that was taken back, is removed; nobody is told anything. */
    @Test
    void aDraftNobodyKnows() {
        var id = UUID.randomUUID();
        uploads.putObject(b -> b.bucket(BUCKET).key("uploads/" + id), RequestBody.fromBytes(photo()));
        assertThat(announce(id, Instant.now())).isEqualTo(204);
        until().until(() -> !result(id).isEmpty());
        assertThat(result(id)).isEqualTo("{\"outcome\":\"nothing-to-do\",\"reason\":\"unknown-draft\"}");
        assertThat(files("uploads/" + id)).isEmpty();
        assertThat(steps(id, "ben").getStatusCode().value()).isEqualTo(404);
    }

    /** The same event twice: while it runs, after it has run, and when Temporal has forgotten that it did. */
    @Test
    void announcedAgainAndAgainItIsMadeOnce() {
        var id = upload("photo", photo());
        for (int i = 0; i < 3; i++) {
            assertThat(announce(id, Instant.now())).isEqualTo(204);
        }
        posted(id);
        until().until(() -> !result(id).isEmpty());
        assertThat(announce(id, Instant.now())).isEqualTo(204);
        assertThat(runs(id)).isEqualTo(1);
        var published = files("media/" + id + "/");

        temporal.blockingStub().deleteWorkflowExecution(DeleteWorkflowExecutionRequest.newBuilder().setNamespace("default")
                .setWorkflowExecution(WorkflowExecution.newBuilder().setWorkflowId("media-" + id)).build());
        Awaitility.await().atMost(Duration.ofMinutes(2)).until(() -> result(id).equals("forgotten"));
        assertThat(announce(id, Instant.now())).isEqualTo(204);
        until().until(() -> result(id).contains("already-posted"));
        assertThat(files("media/" + id + "/").values()).extracting(S3Object::lastModified)
                .containsExactlyElementsOf(published.values().stream().map(S3Object::lastModified).toList());
        assertThat(POST.drafts.get(id.toString()).calls).containsExactly("start", "ready", "start");
        assertThat(files("uploads/" + id)).hasSize(1);
    }

    /** post-service did it, but its answer got lost, twice: asked again it names the same post. */
    @Test
    void readyAnsweredTwice() {
        var id = UUID.randomUUID();
        POST.upload(id, "photo").losesAnswersToReady = 2;
        uploads.putObject(b -> b.bucket(BUCKET).key("uploads/" + id), RequestBody.fromBytes(photo()));
        announce(id, Instant.now());
        until().until(() -> !result(id).isEmpty());
        var draft = POST.drafts.get(id.toString());
        assertThat(result(id)).isEqualTo("{\"outcome\":\"posted\",\"postId\":\"" + draft.postId + "\"}");
        assertThat(draft.calls).containsExactly("start", "ready", "ready", "ready");
        assertThat(files("media/" + id + "/")).hasSize(6);
    }

    /** It can't happen, and if it does: a run that ended well would be in the way of the real one, which has the same id. */
    @Test
    void aDraftThatIsntUploadedYetFailsItsRunAndTheNextOneCanStart() {
        var id = upload("photo", photo());
        POST.drafts.get(id.toString()).status = "uploading";
        announce(id, Instant.now());
        until().until(() -> result(id).equals("failed"));
        assertThat(files("uploads/" + id)).as("nothing is removed").hasSize(1);

        POST.drafts.get(id.toString()).status = "uploaded";
        POST.waiting.add(id);                                                                 // post-service names it, a minute later
        posted(id);
        assertThat(runs(id)).isEqualTo(2);
        assertThat(facts(id)).contains("Nobody announced this file: found by asking");
    }

    @Test
    void aDraftThatWasNeverAnnouncedIsFoundByAsking() {
        var id = upload("photo", photo());
        POST.waiting.addAll(List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), id));      // on the second page
        posted(id);
        assertThat(facts(id)).contains("Nobody announced this file: found by asking");
        until().until(() -> runs(id) == 1);
    }

    /** J8: whoever posts right behind three files made to hold up everybody has a post in time. */
    @Test
    void aGoodPhotoBehindThreeThatNeverEnd() {
        var bomb = Photos.manyScans(8256, 6192, 75_000);
        assertThat(bomb.length).as("as large as a photo may be").isBetween(7_000_000, 8 * 1024 * 1024);
        var bombs = List.of(upload("photo", bomb), upload("photo", bomb), upload("photo", bomb));
        bombs.forEach(id -> announce(id, Instant.now()));
        until().until(() -> bombs.stream().anyMatch(id -> tries(id) > 0));
        var good = upload("photo", photo());
        announce(good, Instant.now());
        Awaitility.await().atMost(Duration.ofSeconds(15)).ignoreExceptions().until(() -> POST.drafts.get(good.toString()).status.equals("posted"));
        bombs.forEach(id -> until().until(() -> POST.drafts.get(id.toString()).status.equals("refused")));
        assertThat(POST.drafts.get(bombs.getFirst().toString()).report.path("reason").asString()).isEqualTo("too-demanding");
    }

    /** With the settings of the app: what is given up too early, or missed too late, is nobody's to see in a test that ends well. */
    @Test
    void howLongItWaits() {
        for (var kind : List.of("photo", "video")) {
            var id = upload(kind, kind.equals("photo") ? photo() : film("320x180", 2));
            announce(id, Instant.now());
            until().until(() -> !result(id).isEmpty());
            var tasks = client().fetchHistory("media-" + id).getEvents().stream().filter(e -> e.hasActivityTaskScheduledEventAttributes())
                    .map(e -> e.getActivityTaskScheduledEventAttributes()).toList();
            assertThat(tasks).hasSizeGreaterThan(3).allSatisfy(task -> {
                assertThat(task.getHeartbeatTimeout().getSeconds()).as("a dead worker is missed after").isEqualTo(10);
                assertThat(task.getScheduleToCloseTimeout().getSeconds()).as("tried for a day").isEqualTo(24 * 3600);
                assertThat(task.getRetryPolicy().getMaximumAttempts()).as("however often").isZero();
            });
        }
    }

    /** The original is the one thing that can't be made again. Somebody else has settled the draft while it was being processed. */
    @Test
    void whoseOriginalIsRemovedAndWhose() {
        var gone = settledAt("ready", "discarded", photo());
        until().until(() -> result(gone).equals("{\"outcome\":\"nothing-to-do\",\"reason\":\"draft-closed\"}"));
        assertThat(files("uploads/" + gone)).as("nobody wants it").isEmpty();
        assertThat(files("media/" + gone + "/")).isEmpty();

        var notUploaded = settledAt("ready", "uploading", photo());
        until().until(() -> result(notUploaded).equals("failed"));
        assertThat(files("uploads/" + notUploaded)).as("the next run needs it").hasSize(1);

        var refusedButPosted = UUID.randomUUID();
        for (var made : List.of("media/", "work/")) {
            admin.putObject(b -> b.bucket(BUCKET).key(made + refusedButPosted + "/320.jpg"), RequestBody.fromString("a run that was quicker made it"));
        }
        settledAt(refusedButPosted, "refused", "posted", "a text".getBytes(StandardCharsets.UTF_8));
        until().until(() -> result(refusedButPosted).equals("{\"outcome\":\"nothing-to-do\",\"reason\":\"draft-closed\"}"));
        assertThat(files("uploads/" + refusedButPosted)).as("a post's original stays").hasSize(1);
        assertThat(files("media/" + refusedButPosted + "/")).as("and its files").hasSize(1);
        assertThat(files("work/" + refusedButPosted + "/")).isEmpty();

        var refusedButNotUploaded = settledAt("refused", "uploading", "a text".getBytes(StandardCharsets.UTF_8));
        until().until(() -> result(refusedButNotUploaded).equals("failed"));
        assertThat(files("uploads/" + refusedButNotUploaded)).hasSize(1);
    }

    private UUID settledAt(String call, String status, byte[] file) {
        return settledAt(UUID.randomUUID(), call, status, file);
    }

    private UUID settledAt(UUID id, String call, String status, byte[] file) {
        POST.upload(id, "photo").becomes.put(call, status);
        uploads.putObject(b -> b.bucket(BUCKET).key("uploads/" + id), RequestBody.fromBytes(file));
        announce(id, Instant.now());
        return id;
    }

    /** Most films begin in the dark. */
    @Test
    void theStillIsFromAThirdIntoAShortVideoToo() throws IOException {
        var film = Files.readAllBytes(Films.make("begins-dark.mp4", "-f", "lavfi", "-i", "color=red:s=640x360:r=25:d=6", "-vf",
                "drawbox=color=black:t=fill:enable='lt(t,1.5)'", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p"));
        var id = upload("video", film);
        announce(id, Instant.now());
        posted(id);
        var still = ImageIO.read(new ByteArrayInputStream(read("media/" + id + "/640.jpg")));
        assertThat(new Color(still.getRGB(320, 180)).getRed()).as("red, not black").isGreaterThan(200);
    }

    @Test
    void storageMayBeAwayForAsLongAsItLikes(CapturedOutput log) {
        ImageTools.holdPiece(1);
        var video = upload("video", film("1280x720", 20));
        announce(video, Instant.now());
        until().until(() -> ImageTools.holds() && steps(video, "ben").getBody().matches("(?s).*\"pieces\":\\{\"total\":15,\"done\":[1-9],.*"));
        STORAGE_GATE.shut();
        ImageTools.letGo();
        var photo = upload("photo", photo());
        announce(photo, Instant.now());
        until().until(() -> tries(video) > 12 && tries(photo) > 12);

        var now = JSON.readTree(steps(photo, "ben").getBody());
        assertThat(now.path("trouble").path("what").asString()).isEqualTo("storage");
        assertThat(now.path("step").asString()).isEqualTo("making");
        assertThat(now.path("facts").toString()).contains("Storage isn't answering; ");
        assertThat(JSON.readTree(steps(video, "ben").getBody()).path("trouble").path("what").asString()).isEqualTo("storage");
        assertThat(readiness()).as("storage isn't in it").isEqualTo(200);

        STORAGE_GATE.open();
        posted(photo);
        posted(video);
        assertThat(JSON.readTree(steps(video, "ben").getBody()).path("pieces").path("tries").asInt()).as("waiting isn't transcoding").isBetween(15, 18);
        until().until(() -> {
            var another = upload("photo", photo());                   // somebody has to ask it
            announce(another, Instant.now());
            posted(another);
            return log.getOut().contains("storage is back");
        });
        assertThat(log.getOut().lines().filter(l -> l.contains("storage isn't answering"))).hasSize(1);
        assertThat(log.getOut().lines().filter(l -> l.contains("storage is back"))).hasSize(1);
    }

    @Test
    void postServiceMayBeAwayAtTheBeginAndAtTheEnd() {
        var late = upload("photo", photo());
        POST.away = true;
        announce(late, Instant.now());
        until().until(() -> tries(late) > 12);
        assertThat(steps(late, "ben").getStatusCode().value()).as("nobody has said yet whose it is").isEqualTo(404);
        POST.away = false;
        posted(late);

        ImageTools.holdPiece(1);
        var id = upload("video", film("640x360", 9));
        announce(id, Instant.now());
        until().until(() -> ImageTools.holds() && steps(id, "ben").getStatusCode().value() == 200);
        POST.away = true;
        ImageTools.letGo();
        until().until(() -> steps(id, "ben").getBody().contains("\"what\":\"post-service\""));
        until().until(() -> tries(id) > 12);
        assertThat(JSON.readTree(steps(id, "ben").getBody()).path("step").asString()).isEqualTo("publishing");
        assertThat(POST.drafts.get(id.toString()).status).isEqualTo("processing");
        POST.away = false;
        posted(id);
    }

    /** J8, and who announces one thing and sends another. In our words, with nothing published, and the file is gone. */
    @Test
    void whatIsntWhatItClaims(CapturedOutput log) throws IOException {
        var text = "This is only a text, not a photo.\n".repeat(200).getBytes(StandardCharsets.UTF_8);
        refused(upload("photo", text), "not-a-photo", "This isn't a photo we can read. JPEG, PNG and WebP work, without animation.");
        refused(upload("video", text), "not-a-video", "This isn't a video we can read.");
        refused(upload("photo", film("640x360", 2)), "not-a-photo", "This isn't a photo we can read. JPEG, PNG and WebP work, without animation.");
        refused(upload("video", photo()), "not-a-video", "This isn't a video we can read.");
        refused(upload("video", Files.readAllBytes(Films.make("three-minutes.mp4", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=1:d=180", "-c:v", "libx264",
                "-preset", "ultrafast", "-pix_fmt", "yuv420p"))), "too-long", "This video is longer than 90 seconds.");
        refused(upload("photo", new byte[8 * 1024 * 1024 + 1]), "too-demanding", "This file needs more time or memory than we give one post.");      // more than was announced
        assertThat(log.getOut()).doesNotContain("This is only a text");
    }

    /** Nobody can bring it back, so nobody waits for a day; and it isn't said that the file was broken. */
    @Test
    void anUploadedFileThatIsGone() {
        for (var kind : List.of("photo", "video")) {
            var id = UUID.randomUUID();
            POST.upload(id, kind);
            long before = System.nanoTime();
            refused(id, "gave-up", "Something on our side kept going wrong with this file. Please post it again.");
            assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(30));
        }
    }

    private void refused(UUID id, String reason, String text) {
        announce(id, Instant.now());
        until().until(() -> POST.drafts.get(id.toString()).status.equals("refused"));
        var report = POST.drafts.get(id.toString()).report;
        assertThat(report.toString()).isEqualTo(JSON.createObjectNode().put("reason", reason).put("text", text).toString());
        until().until(() -> !result(id).isEmpty());                    // it is said first, and removed then
        assertThat(files("media/" + id + "/")).isEmpty();
        assertThat(files("work/" + id + "/")).isEmpty();
        assertThat(result(id)).isEqualTo("{\"outcome\":\"refused\",\"reason\":\"" + reason + "\"}");
        assertThat(files("uploads/" + id)).as("the original goes, once it was said").isEmpty();
        assertThat(client().fetchHistory("media-" + id).toJson(false)).doesNotContain("Invalid data", "task-", WORK.toString());
    }

    @Test
    void withoutTemporalItSaysSoAndGoesOnLater(CapturedOutput log) {
        var id = upload("photo", photo());
        assertThat(readiness()).isEqualTo(200);
        TEMPORAL_GATE.shut();
        assertThat(readiness()).isEqualTo(503);
        long before = System.nanoTime();
        assertThat(announce(id, Instant.now())).isEqualTo(503);
        var steps = steps(id, "ben");
        assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(8));
        assertThat(steps.getStatusCode().value()).isEqualTo(503);
        assertThat(steps.getBody()).contains("\"code\":\"temporal-unavailable\"");
        assertThat(steps.getHeaders().getFirst("Retry-After")).isEqualTo("1");

        TEMPORAL_GATE.open();
        until().until(() -> announce(id, Instant.now()) == 204);       // as storage does
        posted(id);
        temporalIsBack(log);
        assertThat(log.getOut().lines().filter(l -> l.contains("Temporal isn't answering"))).hasSize(1);
        assertThat(log.getOut().lines().filter(l -> l.contains("WARN") || l.contains("ERROR"))).hasSizeLessThan(5);
    }

    /** As in compose, where nobody asks for its health and for minutes nobody may post anything. */
    @Test
    void anOutageIsInTheLogAlsoWhenNobodyAsks(CapturedOutput log) {
        TEMPORAL_GATE.shut();
        try {
            until().until(() -> log.getOut().contains("Temporal isn't answering"));
        } finally {
            TEMPORAL_GATE.open();
        }
        until().until(() -> log.getOut().contains("Temporal is back"));
        assertThat(log.getOut().lines().filter(l -> l.contains("Temporal isn't answering"))).hasSize(1);
    }

    /** And says so: else the next test's outage would be the same one still. */
    private void temporalIsBack(CapturedOutput log) {
        until().until(() -> readiness() == 200 && log.getOut().contains("Temporal is back"));
    }

    @Test
    void temporalMayGoInTheMiddleOfAVideo(CapturedOutput log) {
        ImageTools.holdPiece(1);
        var id = upload("video", film("1280x720", 20));
        announce(id, Instant.now());
        until().until(() -> ImageTools.holds() && steps(id, "ben").getBody().matches("(?s).*\"pieces\":\\{\"total\":15,\"done\":[1-9],.*"));
        TEMPORAL_GATE.shut();
        assertThat(steps(id, "ben").getStatusCode().value()).isEqualTo(503);
        ImageTools.letGo();
        Awaitility.await().pollDelay(Duration.ofSeconds(3)).until(() -> readiness() == 503);      // pieces end meanwhile
        TEMPORAL_GATE.open();
        posted(id);
        assertThat(runs(id)).isEqualTo(1);
        temporalIsBack(log);
    }

    @Test
    void whatAKilledWorkerLeftIsGone() {
        assertThat(WORK.resolve("instance-killed")).doesNotExist();
    }

    @Test
    void itsKeyOpensItsOwnPrefixesOnly() {
        var key = Infra.storageAs("processing-service", "PROCESSING_STORAGE_SECRET");
        try {
            assertThat(catchThrowable(() -> key.putObject(b -> b.bucket(BUCKET).key("uploads/x"), RequestBody.fromString("x"))))
                    .hasMessageContaining("403");
        } finally {
            key.close();
        }
    }

    private static ConditionFactory until() {
        return Awaitility.await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofMillis(100)).ignoreExceptions();
    }

    private static byte[] film(String size, int seconds) {
        try {
            return Files.readAllBytes(Films.film(size, seconds));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static UUID upload(String kind, byte[] file) {
        var id = UUID.randomUUID();
        POST.upload(id, kind);
        uploads.putObject(b -> b.bucket(BUCKET).key("uploads/" + id), RequestBody.fromBytes(file));
        return id;
    }

    private static void posted(UUID id) {
        until().failFast(() -> POST.drafts.get(id.toString()).status.equals("refused"))
                .until(() -> POST.drafts.get(id.toString()).status.equals("posted"));
    }

    private static List<String> expected(int pieces, List<String> qualities, List<Integer> widths) {
        var all = new ArrayList<>(List.of("master.m3u8"));
        widths.forEach(w -> all.addAll(List.of(w + ".webp", w + ".jpg")));
        for (var folder : Stream.concat(qualities.stream(), Stream.of("sound")).toList()) {
            all.addAll(List.of(folder + "/index.m3u8", folder + "/init.mp4"));
            for (int i = 0; i < pieces; i++) {
                all.add(folder + "/0000" + i + ".m4s");
            }
        }
        return all;
    }

    private static Map<String, S3Object> files(String prefix) {
        var all = new TreeMap<String, S3Object>();
        admin.listObjectsV2Paginator(b -> b.bucket(BUCKET).prefix(prefix)).contents()
                .forEach(o -> all.put(o.key().substring(prefix.length()), o));
        return all;
    }

    private static byte[] read(String key) {
        return admin.getObjectAsBytes(b -> b.bucket(BUCKET).key(key)).asByteArray();
    }

    private int announce(UUID id, Instant completedAt) {
        return post(StorageEvent.of(id, completedAt), STORAGE, MediaType.APPLICATION_JSON);
    }

    private int post(String body, String token, MediaType type) {
        return RestClient.create("http://127.0.0.1:" + port).post().uri("/storage-events").contentType(type)
                .header("Authorization", "Bearer " + token).body(body)
                .retrieve().onStatus(s -> true, (request, response) -> { }).toBodilessEntity().getStatusCode().value();
    }

    private ResponseEntity<String> steps(UUID id, String person) {
        return RestClient.create("http://127.0.0.1:" + port).get().uri("/api/drafts/{id}/steps", id)
                .headers(h -> {
                    h.set("X-Caller-Token", GATEWAY);
                    if (person != null) {
                        h.set("X-User-Id", person);
                    }
                })
                .retrieve().onStatus(s -> true, (request, response) -> { }).toEntity(String.class);
    }

    private String facts(UUID id) {
        return JSON.readTree(steps(id, "ben").getBody()).path("facts").toString();
    }

    private int readiness() {
        return RestClient.create("http://127.0.0.1:" + managementPort).get().uri("/actuator/health/readiness")
                .retrieve().onStatus(s -> true, (request, response) -> { }).toBodilessEntity().getStatusCode().value();
    }

    /** The tries of the task that was tried most often. */
    private static int tries(UUID id) {
        return temporal.blockingStub().describeWorkflowExecution(DescribeWorkflowExecutionRequest.newBuilder()
                        .setNamespace("default").setExecution(WorkflowExecution.newBuilder().setWorkflowId("media-" + id)).build())
                .getPendingActivitiesList().stream().mapToInt(a -> a.getAttempt()).max().orElse(0);
    }

    private static int runs(UUID id) {
        var query = "TaskQueue='" + Queues.STEPS + "'" + (id == null ? "" : " AND WorkflowId='media-" + id + "'");
        return temporal.blockingStub().listWorkflowExecutions(ListWorkflowExecutionsRequest.newBuilder()
                .setNamespace("default").setQuery(query).setPageSize(1000).build()).getExecutionsCount();
    }

    /** What the newest run ended with; empty while it runs. */
    private static String result(UUID id) {
        try {
            var last = client().fetchHistory("media-" + id).getLastEvent();
            return last.hasWorkflowExecutionCompletedEventAttributes() ? last.getWorkflowExecutionCompletedEventAttributes()
                    .getResult().getPayloads(0).getData().toStringUtf8() : last.hasWorkflowExecutionFailedEventAttributes() ? "failed" : "";
        } catch (StatusRuntimeException | WorkflowNotFoundException e) {
            return "forgotten";
        }
    }

    private static WorkflowClient client() {
        return WorkflowClient.newInstance(temporal);
    }
}
