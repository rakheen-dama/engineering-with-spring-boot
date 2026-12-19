package com.engineeringwithspringboot.showcase.youtube.processing;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.processing.clip.Queues;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Compose;
import com.engineeringwithspringboot.showcase.youtube.processing.support.FakeVideoService;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Films;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Gate;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Infra;
import com.engineeringwithspringboot.showcase.youtube.processing.support.StorageEvent;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.workflowservice.v1.DeleteWorkflowExecutionRequest;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.api.workflowservice.v1.ListWorkflowExecutionsRequest;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import java.io.IOException;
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
 * The service with a real Temporal, real storage under its own key, and this machine's ffmpeg; video-service is made from the
 * contract. Waits that take minutes in the app (the pause between two tries, the question for waiting clips) are short here.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=processing-service", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "PRLIMIT=", "CHOOM=", "RETRY_PAUSE_MAX=200ms", "processing.video-service.ask-every=1s",
        "MAX_CLIP_LENGTH=10m"})
@ExtendWith(OutputCaptureExtension.class)
class ServiceTest {

    private static final String GATEWAY = Compose.secret("GATEWAY_TO_PROCESSING_TOKEN");
    private static final String STORAGE = Compose.secret("STORAGE_EVENTS_TOKEN");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path WORK = Path.of("build/work-" + ProcessHandle.current().pid()).toAbsolutePath();
    private static final FakeVideoService VIDEO = new FakeVideoService(Compose.secret("PROCESSING_TO_VIDEO_TOKEN"));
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
        Files.createDirectories(WORK.resolve("instance-killed/task-1"));                                 // gap 17
        Files.writeString(WORK.resolve("instance-killed/task-1/source"), "500 MB");
        Map.of("TEMPORAL_ADDRESS", "127.0.0.1:" + TEMPORAL_GATE.port(),
                "STORAGE_URL", "http://127.0.0.1:" + STORAGE_GATE.port(),
                "VIDEO_URL", "http://127.0.0.1:" + VIDEO.port(),
                "PROCESSING_STORAGE_SECRET", Compose.secret("PROCESSING_STORAGE_SECRET"),
                "PROCESSING_TO_VIDEO_TOKEN", Compose.secret("PROCESSING_TO_VIDEO_TOKEN"),
                "GATEWAY_TO_PROCESSING_TOKEN", GATEWAY, "STORAGE_EVENTS_TOKEN", STORAGE,
                "FFMPEG", Films.tool("ffmpeg"), "FFPROBE", Films.tool("ffprobe"), "WORK_DIR", WORK.toString())
                .forEach((name, value) -> registry.add(name, () -> value));
    }

    @BeforeAll
    static void connect() {
        uploads = Infra.storageAs("video-service", "VIDEO_STORAGE_SECRET");
        admin = Infra.storageAs("storage-admin", "STORAGE_ADMIN_SECRET");
        temporal = WorkflowServiceStubs.newServiceStubs(
                WorkflowServiceStubsOptions.newBuilder().setTarget(Infra.temporalAddress()).build());
    }

    @AfterEach
    void everythingIsBack() {
        VIDEO.away = false;
        VIDEO.waiting.clear();
        STORAGE_GATE.open();
        TEMPORAL_GATE.open();
    }

    @AfterAll
    static void close() {
        uploads.close();
        admin.close();
        temporal.shutdownNow();
    }

    @Test
    void anUploadedFileBecomesAClip() throws IOException {
        var id = upload(Films.film("640x360", 9));
        var completed = Instant.now().minusSeconds(5);

        assertThat(announce(id, completed)).isEqualTo(204);
        until().until(() -> steps(id, "tomas").getStatusCode().value() == 200);
        assertThat(steps(id, "mara").getStatusCode().value()).as("somebody else's").isEqualTo(404);
        assertThat(steps(id, null).getStatusCode().value()).isEqualTo(400);
        assertThat(facts(id)).contains("\"announced\"", "storage announced the file 5.");
        ready(id);
        assertThat(steps(id, "tomas").getBody()).contains("\"trouble\":null");

        var report = VIDEO.clips.get(id.toString()).report;
        assertThat(report.path("lengthSeconds").asDouble()).isEqualTo(9.0);
        assertThat(report.path("processing").path("steps").get(0).path("endedAt").asString()).isEqualTo(completed.toString());
        assertThat(report.path("processing").path("pieces").toString()).isEqualTo("{\"total\":6,\"done\":6,\"tries\":6}");
        assertThat(report.path("processing").path("workflowId").asString()).isEqualTo("process-" + id);
        var files = files("media/" + id + "/");
        assertThat(files.keySet()).containsExactlyInAnyOrderElementsOf(expected(3, List.of("480p", "240p")));
        assertThat(report.path("bytes").asLong()).isEqualTo(files.values().stream().mapToLong(S3Object::size).sum());
        assertThat(Map.of("master.m3u8", "application/vnd.apple.mpegurl", "480p/00000.m4s", "video/mp4",
                "sound/00000.m4s", "audio/mp4", "still.jpg", "image/jpeg")).allSatisfy((file, type) -> {
                    var head = admin.headObject(b -> b.bucket("clips").key("media/" + id + "/" + file));
                    assertThat(head.contentType()).as(file).isEqualTo(type);
                    assertThat(head.cacheControl()).isEqualTo("public, max-age=31536000, immutable");
                });
        var last = files.get("master.m3u8").lastModified();
        assertThat(files.values()).as("the playlist that names them is the last").allSatisfy(f ->
                assertThat(f.lastModified()).isBeforeOrEqualTo(last));

        until().until(() -> files("work/" + id + "/").isEmpty());
        until().until(() -> steps(id, "tomas").getBody().contains("\"state\":\"finished\""));
        try (var all = Files.walk(WORK)) {
            assertThat(all.filter(f -> f.getFileName().toString().startsWith("task-"))).as("its own disk is empty again").isEmpty();
        }
    }

    @Test
    void whatCantBeReadIsAnswered204AndStartsNothing() {
        int before = runs(null);
        var event = StorageEvent.of(UUID.randomUUID(), Instant.now());
        for (var body : List.of("", "not json", "[]", "{}", "{\"Records\":[]}", "{\"Records\":[{}]}", "{\"Records\":7}",
                event.replace("uploads%2F", "media%2F"), event.replace("uploads%2F", "uploads%2F..%2F"),
                event.replace("uploads%2F", "uploads%ZZ"), event.replace("\"name\": \"clips\"", "\"name\": \"other\""),
                event.replace("ObjectCreated", "ObjectRemoved"))) {
            assertThat(post(body, STORAGE, MediaType.APPLICATION_JSON)).as(body).isEqualTo(204);
        }
        assertThat(post(event, STORAGE, MediaType.TEXT_PLAIN)).as("the type doesn't matter").isEqualTo(204);
        assertThat(post(event, "somebody-elses-token", MediaType.APPLICATION_JSON)).isEqualTo(401);
        assertThat(post(event, GATEWAY, MediaType.APPLICATION_JSON)).isEqualTo(403);
        until().until(() -> runs(null) == before + 1);       // the text/plain one is a real event, about a clip nobody knows
    }

    /** Gap 5: the lesson would have looked for the file. */
    @Test
    void aClipNobodyKnowsIsLeftAlone() {
        var id = UUID.randomUUID();
        assertThat(announce(id, Instant.now())).isEqualTo(204);
        until().until(() -> result(id).contains("unknown-clip"));
        assertThat(result(id)).isEqualTo("{\"outcome\":\"nothing-to-do\",\"reason\":\"unknown-clip\"}");
        assertThat(steps(id, "tomas").getStatusCode().value()).isEqualTo(404);
    }

    /** The rule about repeated events: while it runs, after it has run, and when Temporal has forgotten that it did. */
    @Test
    void announcedAgainAndAgainItIsMadeOnce() {
        var id = upload(Films.film("640x360", 9));
        assertThat(announce(id, Instant.now())).isEqualTo(204);
        assertThat(announce(id, Instant.now())).isEqualTo(204);
        assertThat(announce(id, Instant.now())).isEqualTo(204);
        until().until(() -> steps(id, "tomas").getStatusCode().value() == 200);
        assertThat(facts(id)).contains("announced again 2 times: already under way, ignored");
        ready(id);
        until().until(() -> !result(id).isEmpty());
        assertThat(announce(id, Instant.now())).isEqualTo(204);
        assertThat(runs(id)).isEqualTo(1);
        var published = files("media/" + id + "/");

        temporal.blockingStub().deleteWorkflowExecution(DeleteWorkflowExecutionRequest.newBuilder().setNamespace("default")
                .setWorkflowExecution(WorkflowExecution.newBuilder().setWorkflowId("process-" + id)).build());
        Awaitility.await().atMost(Duration.ofMinutes(2)).until(() -> result(id).equals("forgotten"));
        assertThat(announce(id, Instant.now())).isEqualTo(204);
        until().until(() -> result(id).contains("already-published"));
        assertThat(files("media/" + id + "/").values()).extracting(S3Object::lastModified)
                .containsExactlyElementsOf(published.values().stream().map(S3Object::lastModified).toList());
        assertThat(VIDEO.clips.get(id.toString()).calls).containsExactly("start", "published", "start");
    }

    /** Gap 3. */
    @Test
    void aClipThatWasNeverAnnouncedIsFoundByAsking() {
        var id = upload(Films.film("640x360", 2));
        VIDEO.waiting.addAll(List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), id));      // on the second page
        ready(id);
        assertThat(facts(id)).contains("nobody announced this file: found by asking video-service");
        assertThat(runs(id)).isEqualTo(1);
    }

    /** Gap 1: ten tries were all the lesson had. */
    @Test
    void storageMayBeAwayForAsLongAsItLikes(CapturedOutput log) {
        var id = upload(Films.film("1280x720", 20));
        announce(id, Instant.now());
        until().until(() -> steps(id, "tomas").getBody().matches("(?s).*\"pieces\":\\{\"total\":15,\"done\":[1-9].*"));
        STORAGE_GATE.shut();
        until().until(() -> tries(id) > 12);

        var now = JSON.readTree(steps(id, "tomas").getBody());
        assertThat(now.path("trouble").path("what").asString()).isEqualTo("storage");
        assertThat(Instant.parse(now.path("trouble").path("since").asString())).isBefore(Instant.now());
        assertThat(now.path("facts").toString()).contains("storage isn't answering; ");
        assertThat(now.path("state").asString()).isEqualTo("running");
        assertThat(readiness()).as("storage isn't in it").isEqualTo(200);

        STORAGE_GATE.open();
        ready(id);
        var pieces = VIDEO.clips.get(id.toString()).report.path("processing").path("pieces");
        assertThat(pieces.path("tries").asInt()).as("waiting isn't transcoding").isBetween(15, 18);
        assertThat(log.getOut().lines().filter(l -> l.contains("storage isn't answering"))).hasSize(1);
        assertThat(log.getOut().lines().filter(l -> l.contains("storage is answering again"))).hasSize(1);
    }

    /** Gap 2. */
    @Test
    void videoServiceMayBeAwayWhenTheClipIsDone() {
        var id = upload(Films.film("640x360", 9));
        announce(id, Instant.now());
        until().until(() -> steps(id, "tomas").getStatusCode().value() == 200);
        VIDEO.away = true;
        until().until(() -> steps(id, "tomas").getBody().contains("\"what\":\"video-service\""));
        until().until(() -> tries(id) > 12);
        assertThat(VIDEO.clips.get(id.toString()).status).isEqualTo("processing");
        VIDEO.away = false;
        ready(id);
    }

    @Test
    void aFileThatIsntAVideoIsRefusedInOurWords(CapturedOutput log) {
        var id = upload(Films.text("text.mp4", "This is only a text, not a film.\n".repeat(200)));
        announce(id, Instant.now());
        until().until(() -> VIDEO.clips.get(id.toString()).status.equals("refused"));
        var report = VIDEO.clips.get(id.toString()).report;
        assertThat(report.path("reason").asString()).isEqualTo("not-a-video");
        assertThat(report.path("text").asString()).isEqualTo("This isn't a video we can read.");
        assertThat(report.path("processing").path("steps").get(1).path("state").asString()).isEqualTo("failed");
        assertThat(report.toString()).doesNotContain("Invalid data", WORK.toString());
        assertThat(log.getOut()).as("ffprobe's own words").contains("Invalid data found");
        assertThat(files("media/" + id + "/")).isEmpty();
        assertThat(files("work/" + id + "/")).isEmpty();
        assertThat(history(id)).doesNotContain("Invalid data", "task-");
    }

    @Test
    void withoutTemporalItSaysSoAndGoesOnLater(CapturedOutput log) {
        var id = upload(Films.film("640x360", 2));
        assertThat(readiness()).isEqualTo(200);
        TEMPORAL_GATE.shut();
        assertThat(readiness()).isEqualTo(503);
        long before = System.nanoTime();
        assertThat(announce(id, Instant.now())).isEqualTo(503);
        var steps = steps(id, "tomas");
        assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(8));
        assertThat(steps.getStatusCode().value()).isEqualTo(503);
        assertThat(steps.getBody()).contains("\"code\":\"temporal-unavailable\"");
        assertThat(steps.getHeaders().getFirst("Retry-After")).isNotBlank();

        TEMPORAL_GATE.open();
        until().until(() -> announce(id, Instant.now()) == 204);       // as storage does
        ready(id);
        until().until(() -> readiness() == 200);
        assertThat(log.getOut().lines().filter(l -> l.contains("Temporal isn't answering"))).hasSize(1);
        assertThat(log.getOut().lines().filter(l -> l.contains("WARN") || l.contains("ERROR"))).hasSizeLessThan(5);
    }

    @Test
    void temporalMayGoInTheMiddleOfAClip() {
        var id = upload(Films.film("1280x720", 20));
        announce(id, Instant.now());
        until().until(() -> steps(id, "tomas").getBody().matches("(?s).*\"pieces\":\\{\"total\":15,\"done\":[1-9].*"));
        TEMPORAL_GATE.shut();
        assertThat(steps(id, "tomas").getStatusCode().value()).isEqualTo(503);
        Awaitility.await().pollDelay(Duration.ofSeconds(3)).until(() -> readiness() == 503);      // pieces end meanwhile
        TEMPORAL_GATE.open();
        ready(id);
        assertThat(runs(id)).isEqualTo(1);
    }

    @Test
    void whatAKilledWorkerLeftIsGone() {
        assertThat(WORK.resolve("instance-killed")).doesNotExist();
    }

    @Test
    void itsKeyOpensItsOwnPrefixesOnly() {
        var key = Infra.storageAs("processing-service", "PROCESSING_STORAGE_SECRET");
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() ->
                key.putObject(b -> b.bucket("clips").key("uploads/x"), RequestBody.fromString("x")))).hasMessageContaining("403");
        key.close();
    }

    private static ConditionFactory until() {
        return Awaitility.await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofMillis(100)).ignoreExceptions();
    }

    private static UUID upload(Path film) {
        var id = UUID.randomUUID();
        VIDEO.upload(id);
        uploads.putObject(b -> b.bucket("clips").key("uploads/" + id), film);
        return id;
    }

    private static void ready(UUID id) {
        until().failFast(() -> VIDEO.clips.get(id.toString()).status.equals("refused"))
                .until(() -> VIDEO.clips.get(id.toString()).status.equals("ready"));
    }

    private static List<String> expected(int pieces, List<String> qualities) {
        var all = new ArrayList<>(List.of("master.m3u8", "still.jpg"));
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
        admin.listObjectsV2Paginator(b -> b.bucket("clips").prefix(prefix)).contents()
                .forEach(o -> all.put(o.key().substring(prefix.length()), o));
        return all;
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
        return RestClient.create("http://127.0.0.1:" + port).get().uri("/api/clips/{id}/steps", id)
                .headers(h -> {
                    h.set("X-Caller-Token", GATEWAY);
                    if (person != null) {
                        h.set("X-User-Id", person);
                    }
                })
                .retrieve().onStatus(s -> true, (request, response) -> { }).toEntity(String.class);
    }

    private String facts(UUID id) {
        return JSON.readTree(steps(id, "tomas").getBody()).path("facts").toString();
    }

    private int readiness() {
        return RestClient.create("http://127.0.0.1:" + managementPort).get().uri("/actuator/health/readiness")
                .retrieve().onStatus(s -> true, (request, response) -> { }).toBodilessEntity().getStatusCode().value();
    }

    /** The tries of the task that was tried most often. */
    private static int tries(UUID id) {
        return temporal.blockingStub().describeWorkflowExecution(DescribeWorkflowExecutionRequest.newBuilder()
                        .setNamespace("default").setExecution(WorkflowExecution.newBuilder().setWorkflowId("process-" + id)).build())
                .getPendingActivitiesList().stream().mapToInt(a -> a.getAttempt()).max().orElse(0);
    }

    private static int runs(UUID id) {
        var query = "TaskQueue='" + Queues.CLIPS + "'" + (id == null ? "" : " AND WorkflowId='process-" + id + "'");
        return temporal.blockingStub().listWorkflowExecutions(ListWorkflowExecutionsRequest.newBuilder()
                .setNamespace("default").setQuery(query).setPageSize(1000).build()).getExecutionsCount();
    }

    /** What the run ended with; empty while it runs. */
    private static String result(UUID id) {
        try {
            var last = client().fetchHistory("process-" + id).getLastEvent();
            return last.hasWorkflowExecutionCompletedEventAttributes() ? last.getWorkflowExecutionCompletedEventAttributes()
                    .getResult().getPayloads(0).getData().toStringUtf8() : "";
        } catch (io.grpc.StatusRuntimeException | io.temporal.client.WorkflowNotFoundException e) {
            return "forgotten";
        }
    }

    private static String history(UUID id) {
        return client().fetchHistory("process-" + id).toJson(false);
    }

    private static io.temporal.client.WorkflowClient client() {
        return io.temporal.client.WorkflowClient.newInstance(temporal);
    }
}
