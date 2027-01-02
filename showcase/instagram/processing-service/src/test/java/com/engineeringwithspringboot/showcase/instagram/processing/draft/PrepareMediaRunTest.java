package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.Order;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.Outcome;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.View;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.StepTasks.Told;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Unusable;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Away;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Infra;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Killed;
import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import io.temporal.activity.Activity;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowFailedException;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.testing.WorkflowReplayer;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerOptions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The order of things, and what happens when one goes wrong: on a real Temporal, with tasks that do what the test says. */
class PrepareMediaRunTest {

    private static final int PIECES = 45;
    private static final Duration SOON = Duration.ofMillis(50);

    private static WorkflowServiceStubs service;
    private static WorkflowClient client;
    private final List<WorkerFactory> workers = new ArrayList<>();
    private final List<WorkflowStub> runs = new ArrayList<>();

    @BeforeAll
    static void connect() {
        service = WorkflowServiceStubs.newServiceStubs(
                WorkflowServiceStubsOptions.newBuilder().setTarget(Infra.temporalAddress()).build());
        client = WorkflowClient.newInstance(service,
                WorkflowClientOptions.newBuilder().setNamespace(Infra.FAKES).build());
    }

    @AfterEach
    void leaveNothingToTheNextTest() {
        for (var run : runs) {
            try {
                run.terminate("the test is over");
            } catch (WorkflowNotFoundException e) {
                // it has ended
            }
        }
        workers.forEach(WorkerFactory::shutdownNow);
        workers.forEach(w -> w.awaitTermination(10, TimeUnit.SECONDS));
    }

    private WorkerFactory worker(FakeTasks tasks) {
        var factory = WorkerFactory.newInstance(client);
        var options = WorkerOptions.newBuilder().setMaxHeartbeatThrottleInterval(Duration.ofMillis(1));
        var steps = factory.newWorker(Queues.STEPS, options.build());
        steps.registerWorkflowImplementationTypes(PrepareMediaRun.class);
        steps.registerActivitiesImplementations(tasks);
        factory.newWorker(Queues.PHOTOS, options.setMaxConcurrentActivityExecutionSize(1).build()).registerActivitiesImplementations(tasks);
        factory.newWorker(Queues.VIDEOS, options.setMaxConcurrentActivityExecutionSize(3).build()).registerActivitiesImplementations(tasks);
        factory.start();
        workers.add(factory);
        return factory;
    }

    private WorkflowStub start(Duration giveUpAfter) {
        return start(UUID.randomUUID().toString(), giveUpAfter);
    }

    private WorkflowStub start(String id, Duration giveUpAfter) {
        var run = client.newWorkflowStub(PrepareMedia.class,
                WorkflowOptions.newBuilder().setWorkflowId("media-" + id).setTaskQueue(Queues.STEPS).build());
        WorkflowClient.start(run::prepare, new Order(id, Instant.now(), Instant.now(), SOON, giveUpAfter));
        runs.add(WorkflowStub.fromTyped(run));
        return runs.getLast();
    }

    private WorkflowStub start() {
        return start(Duration.ofMinutes(1));
    }

    private static Outcome result(WorkflowStub run) throws Exception {
        return run.getResult(120, TimeUnit.SECONDS, Outcome.class);
    }

    private static int at(FakeTasks tasks, String line) {
        assertThat(tasks.log).contains(line);
        return tasks.log.indexOf(line);
    }

    private static View view(WorkflowStub run) {
        return run.query("view", View.class);
    }

    @Test
    void aPhotoIsOneTask() throws Exception {
        var tasks = new FakeTasks("photo");
        worker(tasks);
        var run = start();

        assertThat(result(run)).isEqualTo(Outcome.posted("the-post"));
        assertThat(tasks.log).as("the upload stays").containsExactly("+ ask", "- ask", "+ photo", "- photo", "+ ready", "- ready",
                "+ removeWork", "- removeWork");
        var media = tasks.ready.getFirst();
        assertThat(media.width() + "x" + media.height()).isEqualTo("1080x810");
        assertThat(media.video()).isNull();
        assertThat(media.pictures()).hasSize(2);
        replays(run);
    }

    @Test
    void aVideoIsMadeStepByStep() throws Exception {
        var tasks = new FakeTasks("video");
        worker(tasks);
        var run = start();

        assertThat(result(run)).isEqualTo(Outcome.posted("the-post"));
        assertThat(tasks.transcoded).hasValue(PIECES);
        var media = tasks.ready.getFirst();
        assertThat(media.width() + "x" + media.height()).as("the largest quality's, not the source's").isEqualTo("1280x720");
        assertThat(media.video().seconds()).isEqualTo(60);
        assertThat(media.video().sound()).isTrue();
        assertThat(media.video().qualities()).extracting(Media.VideoQuality::bitsPerSecond).containsExactly(3L, 2L, 1L);
        assertThat(at(tasks, "+ playlists")).as("playlists after all they name, and the stills")
                .isGreaterThan(tasks.log.lastIndexOf("- piece-240p-14")).isGreaterThan(at(tasks, "- sound")).isGreaterThan(at(tasks, "- stills"));
        assertThat(at(tasks, "+ ready")).isGreaterThan(at(tasks, "- playlists"));
        assertThat(at(tasks, "+ removeWork")).isGreaterThan(at(tasks, "- ready"));
        assertThat(tasks.log).noneMatch(l -> l.contains("removeUpload") || l.contains("removeMade"));
        assertThat(view(run)).satisfies(v -> {
            assertThat(v.stage()).isEqualTo(PrepareMedia.Stage.FINISHED);
            assertThat(List.of(v.pieces(), v.done(), v.tries(), v.lost())).isEqualTo(List.of(PIECES, PIECES, PIECES, 0));
        });
        replays(run);
    }

    /** A kind for itself: a photo doesn't wait for a video, whatever that takes. */
    @Test
    void aPhotoOvertakesAVideo() throws Exception {
        var tasks = new FakeTasks("video");
        var go = new CountDownLatch(1);
        tasks.during = (task, time) -> FakeTasks.await(go);
        worker(tasks);
        var video = start();
        try {
            Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> tasks.transcoded.get() > 0);
            tasks.answer = FakeTasks.yes("photo", 1);
            assertThat(result(start())).isEqualTo(Outcome.posted("the-post"));
            assertThat(tasks.ready).hasSize(1);
        } finally {
            go.countDown();
        }
        assertThat(result(video)).isEqualTo(Outcome.posted("the-post"));
    }

    @Test
    void anOutageLongerThanAFewTriesFailsNothing() throws Exception {
        var tasks = new FakeTasks("video");
        tasks.before = (task, time) -> {
            if (List.of("piece-720p-3", "stills", "playlists").contains(task) && time <= 12) {
                throw new Away("storage");
            }
            if (List.of("ask", "ready").contains(task) && time <= 12) {
                throw new Away("post-service");
            }
        };
        worker(tasks);
        var run = start();

        assertThat(result(run)).isEqualTo(Outcome.posted("the-post"));
        assertThat(tasks.times.get("ready")).hasValue(13);
        assertThat(tasks.times.get("piece-720p-3")).hasValue(13);
        assertThat(view(run).tries()).as("waiting for storage isn't transcoding").isEqualTo(45);
        assertThat(tasks.refused).isEmpty();
    }

    @Test
    void afterADayItGivesUpAndSaysSo() throws Exception {
        for (var kind : List.of("photo", "video")) {
            var tasks = new FakeTasks(kind);
            tasks.before = (task, time) -> {
                if (List.of("photo", "check").contains(task)) {
                    throw new Away("storage");
                }
            };
            var worker = worker(tasks);

            assertThat(result(start(Duration.ofSeconds(3)))).isEqualTo(Outcome.refused(Reason.GAVE_UP));
            assertThat(tasks.refused).containsExactly(Reason.GAVE_UP);
            worker.shutdownNow();
            worker.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    /** Whether the last try of a report got through nobody knows: then it may be a post, and its files and its original have to stay. */
    @Test
    void whenNobodyAnswersTheReportNothingIsRemoved() {
        var tasks = new FakeTasks("photo");
        tasks.before = (task, time) -> {
            if (task.equals("ready")) {
                throw new Away("post-service");
            }
        };
        worker(tasks);
        assertThatThrownBy(() -> result(start(Duration.ofSeconds(3)))).isInstanceOf(WorkflowFailedException.class);
        assertThat(tasks.log).noneMatch(l -> l.contains("remove"));
        assertThat(tasks.refused).isEmpty();
    }

    @Test
    void whatBecomesOfTheTidyingUpDoesntDecide() throws Exception {
        var tasks = new FakeTasks("photo");
        tasks.before = (task, time) -> {
            if (task.startsWith("remove") && !task.equals("removeMade")) {
                throw new Away("storage");
            }
        };
        worker(tasks);
        assertThat(result(start(Duration.ofSeconds(3)))).isEqualTo(Outcome.posted("the-post"));

        tasks.before = (task, time) -> {
            if (task.equals("photo")) {
                throw new Unusable(Reason.NOT_A_PHOTO);
            }
            if (task.startsWith("remove")) {
                throw new Away("storage");
            }
        };
        assertThat(result(start(Duration.ofSeconds(3)))).isEqualTo(Outcome.refused(Reason.NOT_A_PHOTO));
    }

    /** contracts/drafts.md, "Starting a run": the original of a post is kept, of anything else nobody needs it. */
    @Test
    void aDraftThatNeedsNothing() throws Exception {
        var tasks = new FakeTasks("photo");
        worker(tasks);

        tasks.answer = FakeTasks.no("already-posted");
        assertThat(result(start())).isEqualTo(Outcome.nothingToDo("already-posted"));
        assertThat(tasks.log).containsExactly("+ ask", "- ask");

        for (var reason : List.of("already-refused", "unknown-draft")) {
            tasks.log.clear();
            tasks.answer = FakeTasks.no(reason);
            assertThat(result(start())).isEqualTo(Outcome.nothingToDo(reason));
            assertThat(tasks.log).containsExactly("+ ask", "- ask", "+ removeUpload", "- removeUpload");
        }
    }

    /** contracts/drafts.md, "Refusing": said first, and removed only when post-service has agreed. */
    @Test
    void aRefusedPhoto() throws Exception {
        var tasks = new FakeTasks("photo");
        tasks.before = (task, time) -> {
            if (task.equals("photo")) {
                throw new Unusable(Reason.HEIC);
            }
        };
        worker(tasks);
        var run = start();

        assertThat(result(run)).isEqualTo(Outcome.refused(Reason.HEIC));
        assertThat(tasks.times.get("photo")).as("its word is final").hasValue(1);
        assertThat(tasks.refused).containsExactly(Reason.HEIC);
        assertThat(tasks.log).containsExactly("+ ask", "- ask", "+ photo", "+ refused", "- refused", "+ removeMade", "- removeMade",
                "+ removeUpload", "- removeUpload");
        replays(run);
    }

    /** The draft is closed, or gone: what was made is taken back. The original only when nobody can ever want it. */
    @Test
    void aDraftThatWasClosedMeanwhile() throws Exception {
        var tasks = new FakeTasks("photo");
        worker(tasks);
        tasks.told = new Told(null, "draft-closed", true);
        assertThat(result(start())).isEqualTo(Outcome.nothingToDo("draft-closed"));
        assertThat(tasks.log.subList(at(tasks, "- ready") + 1, tasks.log.size()))
                .containsExactly("+ removeMade", "- removeMade", "+ removeUpload", "- removeUpload");

        tasks.log.clear();
        tasks.answer = FakeTasks.yes("photo", 6);
        tasks.toldRefused = new Told(null, "draft-closed", false);              // it is posted after all
        assertThat(result(start())).isEqualTo(Outcome.nothingToDo("draft-closed"));
        assertThat(tasks.log).as("what was published is a post's").containsExactly("+ ask", "- ask", "+ refused", "- refused", "+ removeWork", "- removeWork");

        tasks.log.clear();
        tasks.toldRefused = new Told(null, "draft-closed", true);
        assertThat(result(start())).isEqualTo(Outcome.nothingToDo("draft-closed"));
        assertThat(tasks.log).as("nobody wants it").containsExactly("+ ask", "- ask", "+ refused", "- refused", "+ removeMade", "- removeMade",
                "+ removeUpload", "- removeUpload");
    }

    @Test
    void aRefusedPieceStopsTheOthersBeforeAnythingIsRemoved() throws Exception {
        var tasks = new FakeTasks("video");
        var never = new CountDownLatch(1);
        tasks.during = (task, time) -> {
            if (task.equals("piece-480p-0")) {
                throw new Unusable(Reason.DAMAGED);
            }
            if (task.equals("piece-720p-0")) {
                FakeTasks.await(never);
            }
            Thread.sleep(300);                // so that some of the others are running when it happens
        };
        worker(tasks);
        var run = start();
        try {
            assertThat(result(run)).isEqualTo(Outcome.refused(Reason.DAMAGED));
        } finally {
            never.countDown();
        }
        assertThat(tasks.times.get("piece-480p-0")).as("tries of the refused piece").hasValue(3);
        int refused = at(tasks, "+ refused");
        assertThat(tasks.log.subList(refused, tasks.log.size())).as("nothing else begins, or ends late")
                .containsExactly("+ refused", "- refused", "+ removeMade", "- removeMade", "+ removeUpload", "- removeUpload");
        replays(run);
    }

    /** While storage is away its tasks wait for the next try: they have to be called off as well. */
    @Test
    void whatWaitsForItsNextTryIsCalledOffToo() throws Exception {
        var tasks = new FakeTasks("video");
        tasks.before = (task, time) -> {
            if (task.equals("removeMade")) {
                Thread.sleep(3000);                     // long enough for another try of those that wait
            }
            if (!task.equals("piece-720p-0") && (task.startsWith("piece") || task.equals("sound"))) {
                throw new Away("storage");
            }
        };
        tasks.during = (task, time) -> {
            throw new Unusable(Reason.TOO_DEMANDING);
        };
        worker(tasks);

        assertThat(result(start())).isEqualTo(Outcome.refused(Reason.TOO_DEMANDING));
        int refused = at(tasks, "+ refused");
        assertThat(tasks.log.subList(refused, tasks.log.size())).noneMatch(l -> l.contains("piece"));
    }

    /** One kill may be anybody's doing. Five of the same task are its file's, and each takes others with it. */
    @ParameterizedTest
    @ValueSource(strings = {"photo", "check", "cut", "piece-480p-0", "stills"})
    void aTaskThatIsKilledAgainAndAgainIsTooDemanding(String killed) throws Exception {
        var tasks = new FakeTasks(killed.equals("photo") ? "photo" : "video");
        tasks.before = (task, time) -> {
            if (task.equals(killed)) {
                throw new Killed(task + " was killed");
            }
        };
        worker(tasks);

        assertThat(result(start())).isEqualTo(Outcome.refused(Reason.TOO_DEMANDING));
        assertThat(tasks.times.get(killed)).hasValue(5);
    }

    /** Four kills, and eight full disks in between, and storage away: nobody is refused for that. */
    @Test
    void killsAreCountedApartFromEverythingElse() throws Exception {
        for (var kind : List.of("photo", "video")) {
            var tasks = new FakeTasks(kind);
            FakeTasks.Script trouble = (task, time) -> {
                if (List.of("photo", "piece-480p-0").contains(task) && time <= 16) {
                    throw time % 4 == 0 ? new Killed("it was killed") : time % 4 == 1 ? new Away("storage")
                            : new OurFault("no space left");
                }
            };
            tasks.before = trouble;
            tasks.full = true;
            var worker = worker(tasks);
            var run = start();
            assertThat(result(run)).isEqualTo(Outcome.posted("the-post"));
            assertThat(tasks.times.get(kind.equals("photo") ? "photo" : "piece-480p-0")).hasValue(17);
            assertThat(view(run).lost()).as("no worker died").isZero();
            worker.shutdownNow();
            worker.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    /** Whatever it is: if it happens to this file alone, then it is this file's, and it takes a slot from the others each time. */
    @ParameterizedTest
    @CsvSource({"photo, true", "photo, false", "check, true", "piece-480p-0, true"})
    void ourTroubleWithOneFileWhileOthersGetThroughComesToAnEnd(String failing, boolean known) throws Exception {
        var tasks = new FakeTasks(failing.equals("photo") ? "photo" : "video");
        var bad = new AtomicReference<String>();
        var tries = new AtomicInteger();
        tasks.before = (task, time) -> {
            if (task.equals(failing) && Activity.getExecutionContext().getInfo().getWorkflowId().equals(bad.get())) {
                tries.incrementAndGet();
                throw known ? new OurFault("something") : new IllegalStateException("a bug");
            }
        };
        worker(tasks);
        bad.set("media-" + UUID.randomUUID());
        var run = start(bad.get().substring(6), Duration.ofMinutes(2));
        var done = run.getResultAsync(Outcome.class);
        int others = 0;
        while (!done.isDone()) {
            assertThat(others++).as("others that got through meanwhile").isLessThan(60);
            assertThat(result(start())).isEqualTo(Outcome.posted("the-post"));
        }
        assertThat(done.get()).isEqualTo(Outcome.refused(Reason.GAVE_UP));
        assertThat(tries.get()).as("five that count, and the first").isGreaterThanOrEqualTo(6);
    }

    /** Nobody gets through, or the disk is full when it fails and only smaller files do: that is waited for. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void ourTroubleWithEverybodysFilesIsWaitedFor(boolean smallerOnesGetThrough) throws Exception {
        var tasks = new FakeTasks("photo");
        var large = "media-" + UUID.randomUUID();
        var tries = new AtomicInteger();
        var over = new AtomicBoolean();
        tasks.full = smallerOnesGetThrough;
        tasks.before = (task, time) -> {
            if (task.equals("photo") && !over.get() && Activity.getExecutionContext().getInfo().getWorkflowId().equals(large)) {
                tries.incrementAndGet();
                throw new OurFault("no space left");
            }
        };
        worker(tasks);
        var run = start(large.substring(6), Duration.ofMinutes(2));
        for (int i = 0; smallerOnesGetThrough && i < 15; i++) {
            int before = tries.get();
            assertThat(result(start())).isEqualTo(Outcome.posted("the-post"));
            Awaitility.await().atMost(Duration.ofMinutes(1)).until(() -> tries.get() > before);
        }
        Awaitility.await().atMost(Duration.ofMinutes(1)).until(() -> tries.get() >= 15);
        over.set(true);
        assertThat(result(run)).isEqualTo(Outcome.posted("the-post"));
    }

    /** In the one slot for photos, a second try would let one file hold up everybody's for twice as long. */
    @Test
    void howOftenAFileIsTried() throws Exception {
        var tasks = new FakeTasks("photo");
        tasks.before = (task, time) -> {
            if (task.equals("photo")) {
                throw new Unusable(Reason.TOO_DEMANDING);
            }
            if (task.equals("check")) {
                throw new Unusable(Reason.NOT_A_VIDEO);
            }
        };
        worker(tasks);
        assertThat(result(start())).isEqualTo(Outcome.refused(Reason.TOO_DEMANDING));
        assertThat(tasks.times.get("photo")).hasValue(1);
        tasks.answer = FakeTasks.yes("video", 1);
        assertThat(result(start())).isEqualTo(Outcome.refused(Reason.NOT_A_VIDEO));
        assertThat(tasks.times.get("check")).hasValue(1);
    }

    /** All videos share the slots: with more the next one's check would be far behind. */
    @Test
    void atMostFourTasksWaitOrRun() throws Exception {
        var tasks = new FakeTasks("video");
        var go = new CountDownLatch(1);
        tasks.during = (task, time) -> FakeTasks.await(go);
        worker(tasks);
        var run = start();
        try {
            Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> tasks.transcoded.get() == 3 && pending(run) == 4);
        } finally {
            go.countDown();
        }
        assertThat(result(run)).isEqualTo(Outcome.posted("the-post"));
    }

    private static int pending(WorkflowStub run) {
        return service.blockingStub().describeWorkflowExecution(DescribeWorkflowExecutionRequest.newBuilder()
                .setNamespace(Infra.FAKES).setExecution(run.getExecution()).build()).getPendingActivitiesCount();
    }

    /** Another worker carries on with what the first one's run wrote down, and only what was running is done again. */
    @Test
    void anotherWorkerGoesOnWhereTheFirstOneStopped() throws Exception {
        var first = new FakeTasks("video");
        var never = new CountDownLatch(1);
        first.during = (task, time) -> {
            if (first.transcoded.get() > 7) {
                FakeTasks.await(never);
            }
        };
        var dying = worker(first);
        var run = start();
        try {
            Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> first.transcoded.get() >= 10);
            dying.shutdownNow();
            assertThat(dying.isShutdown()).isTrue();

            var second = new FakeTasks("video");
            worker(second);
            assertThat(result(run)).isEqualTo(Outcome.posted("the-post"));
            assertThat(second.times).doesNotContainKeys("ask", "check", "cut");
            int all = first.transcoded.get() + second.transcoded.get();
            assertThat(all).as("at most the 3 that were running are done twice").isBetween(PIECES + 1, PIECES + 3);
            assertThat(view(run).tries()).isEqualTo(all);
        } finally {
            never.countDown();
        }
        replays(run);
    }

    /**
     * {@code draft-not-uploaded}, or a bug: the run fails, and refuses nobody's file. Its id is free then, so the next one may begin;
     * a completed run would be in its way for ever.
     */
    @Test
    void aBugFailsTheRunOnlyAndTheNextOneMayBegin() throws Exception {
        for (var step : List.of("ask", "ready")) {
            var tasks = new FakeTasks("photo");
            tasks.before = (task, time) -> {
                if (task.equals(step)) {
                    throw Failures.bug("post-service says that the draft isn't uploaded");
                }
            };
            var worker = worker(tasks);
            var id = UUID.randomUUID();
            var run = startWith(id);
            assertThatThrownBy(() -> result(run)).isInstanceOf(WorkflowFailedException.class);
            assertThat(tasks.times.get(step)).hasValue(1);
            assertThat(tasks.refused).isEmpty();
            assertThat(tasks.log).noneMatch(l -> l.contains("remove"));

            tasks.before = (task, time) -> { };
            assertThat(result(startWith(id))).isEqualTo(Outcome.posted("the-post"));
            assertThatThrownBy(() -> startWith(id)).as("after one that ended well there is no other")
                    .isInstanceOf(WorkflowExecutionAlreadyStarted.class);
            worker.shutdownNow();
            worker.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    /** As {@code Runs} starts it. */
    private WorkflowStub startWith(UUID id) {
        var run = client.newWorkflowStub(PrepareMedia.class, WorkflowOptions.newBuilder().setWorkflowId("media-" + id)
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_ALLOW_DUPLICATE_FAILED_ONLY)
                .setTaskQueue(Queues.STEPS).build());
        WorkflowClient.start(run::prepare, new Order(id.toString(), null, null, SOON, Duration.ofMinutes(1)));
        runs.add(WorkflowStub.fromTyped(run));
        return runs.getLast();
    }

    /** What failed five times fails again: without this it would be tried for ever, with all its work. */
    @Test
    void theSixthRunDoesNoWork() throws Exception {
        var tasks = new FakeTasks("video");
        tasks.answer = FakeTasks.yes("video", 6);
        worker(tasks);
        var run = start();

        assertThat(result(run)).isEqualTo(Outcome.refused(Reason.GAVE_UP));
        assertThat(tasks.log).containsExactly("+ ask", "- ask", "+ refused", "- refused", "+ removeMade", "- removeMade",
                "+ removeUpload", "- removeUpload");
        replays(run);

        tasks.answer = FakeTasks.yes("video", 5);
        assertThat(result(start())).as("the fifth is a run like any other").isEqualTo(Outcome.posted("the-post"));
    }

    /** 5 GB at 5 MB/s are 1,000 s, and the step has work to do besides. A photo has a minute for everything. */
    @Test
    void aLargeFileHasTimeToArrive() throws Exception {
        var tasks = new FakeTasks("video");
        worker(tasks);
        var run = start(Duration.ofHours(5));
        result(run);
        var limits = limits(run);
        assertThat(limits.get("Check")).isGreaterThanOrEqualTo(1000 + 30);
        assertThat(limits.get("Cut")).isGreaterThanOrEqualTo(1000 + 2 * 3600);
        assertThat(limits.get("Transcode")).as("from one chunk, which may be all of it").isGreaterThanOrEqualTo(1000 + 70);
        tasks.answer = FakeTasks.yes("photo", 1);
        var photo = start();
        result(photo);
        assertThat(limits(photo).get("Photo")).isEqualTo(60);
    }

    private static Map<String, Long> limits(WorkflowStub run) {
        return client.fetchHistory(run.getExecution().getWorkflowId()).getEvents().stream()
                .filter(HistoryEvent::hasActivityTaskScheduledEventAttributes)
                .map(HistoryEvent::getActivityTaskScheduledEventAttributes)
                .collect(Collectors.toMap(a -> a.getActivityType().getName(), a -> a.getStartToCloseTimeout().getSeconds(), (one, same) -> one));
    }

    /** Today's code has to be able to carry on with this history; only names and numbers are in it. */
    private static void replays(WorkflowStub run) throws Exception {
        var history = client.fetchHistory(run.getExecution().getWorkflowId());
        WorkflowReplayer.replayWorkflowExecution(history, PrepareMediaRun.class);
        assertThat(history.toJson(false).length()).isLessThan(600_000);
    }
}
