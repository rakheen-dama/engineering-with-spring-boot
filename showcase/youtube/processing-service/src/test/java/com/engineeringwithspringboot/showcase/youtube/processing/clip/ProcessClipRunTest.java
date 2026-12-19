package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.youtube.processing.clip.ClipTasks.Start;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ProcessClip.Order;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ProcessClip.Outcome;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.PieceState;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.StepState;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Reason;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Unusable;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Away;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Infra;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Killed;
import com.engineeringwithspringboot.showcase.youtube.processing.support.OurFault;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.client.WorkflowFailedException;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.common.converter.DefaultDataConverter;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.testing.WorkflowReplayer;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerOptions;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The order of things, and what happens when one goes wrong: on a real Temporal, with tasks that do what the test says. */
class ProcessClipRunTest {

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
        var clips = factory.newWorker(Queues.CLIPS, options.build());
        clips.registerWorkflowImplementationTypes(ProcessClipRun.class);
        clips.registerActivitiesImplementations(tasks);
        factory.newWorker(Queues.MEDIA, options.setMaxConcurrentActivityExecutionSize(3).build())
                .registerActivitiesImplementations(tasks);
        factory.start();
        workers.add(factory);
        return factory;
    }

    private WorkflowStub start(Duration giveUpAfter) {
        return start(giveUpAfter, SOON);
    }

    private WorkflowStub start(Duration giveUpAfter, Duration pauseMax) {
        var id = UUID.randomUUID().toString();
        var run = client.newWorkflowStub(ProcessClip.class,
                WorkflowOptions.newBuilder().setWorkflowId("process-" + id).setTaskQueue(Queues.CLIPS).build());
        WorkflowClient.start(run::process, new Order(id, Instant.now(), Instant.now(), pauseMax, giveUpAfter));
        runs.add(WorkflowStub.fromTyped(run));
        return runs.getLast();
    }

    private static Outcome result(WorkflowStub run) throws Exception {
        return run.getResult(120, TimeUnit.SECONDS, Outcome.class);
    }

    private static int at(FakeTasks tasks, String line) {
        assertThat(tasks.log).contains(line);
        return tasks.log.indexOf(line);
    }

    @Test
    void aClipIsPublishedStepByStep() throws Exception {
        var tasks = new FakeTasks();
        worker(tasks);
        var run = start(Duration.ofMinutes(1));

        assertThat(result(run)).isEqualTo(Outcome.published());
        assertThat(tasks.transcoded).hasValue(PIECES);
        var clip = tasks.published.getFirst();
        assertThat(clip.lengthSeconds()).isEqualTo(60);
        assertThat(clip.sound()).isTrue();
        assertThat(clip.bytes()).isEqualTo(PIECES * 1000 + 5000 + 300 + 700);
        assertThat(tasks.reported.pieces()).isEqualTo(new Processing.Pieces(45, 45, 45));
        assertThat(tasks.reported.steps()).allSatisfy(s -> assertThat(s.state()).isEqualTo(StepState.DONE))
                .allSatisfy(s -> assertThat(s.endedAt()).isNotNull());
        assertThat(at(tasks, "+ playlists")).as("playlists after all they name")
                .isGreaterThan(tasks.log.lastIndexOf("- piece-240p-14")).isGreaterThan(at(tasks, "- sound"));
        assertThat(at(tasks, "+ reportPublished")).isGreaterThan(at(tasks, "- playlists"));
        assertThat(at(tasks, "+ removeWork")).isGreaterThan(at(tasks, "- reportPublished"));
        replays(run);
    }

    /** Gap 1 and 2: the lesson gave up after 10 tries, about 65 s. */
    @Test
    void anOutageLongerThanTenTriesFailsNothing() throws Exception {
        var tasks = new FakeTasks();
        tasks.before = (task, time) -> {
            if (task.equals("piece-720p-3") && time <= 12) {
                throw new Away("storage");
            }
            if (List.of("ask", "reportPublished").contains(task) && time <= 12) {
                throw new Away("video-service");
            }
        };
        worker(tasks);

        assertThat(result(start(Duration.ofMinutes(1)))).isEqualTo(Outcome.published());
        assertThat(tasks.times.get("reportPublished")).hasValue(13);
        assertThat(tasks.times.get("piece-720p-3")).hasValue(13);
        assertThat(tasks.reported.pieces().tries()).as("waiting for storage isn't transcoding").isEqualTo(45);
    }

    @Test
    void afterADayItGivesUpAndSaysSo() throws Exception {
        var tasks = new FakeTasks();
        tasks.before = (task, time) -> {
            if (task.equals("playlists")) {
                throw new Away("storage");
            }
        };
        worker(tasks);

        assertThat(result(start(Duration.ofSeconds(3)))).isEqualTo(Outcome.refused(Reason.GAVE_UP));
        assertThat(tasks.refused).containsExactly(Reason.GAVE_UP);
        assertThat(at(tasks, "+ reportRefused")).isGreaterThan(at(tasks, "- removeAll"));
    }

    /** Gap 4. */
    @Test
    void whatBecomesOfTheTidyingUpDoesntDecide() throws Exception {
        var tasks = new FakeTasks();
        tasks.before = (task, time) -> {
            if (task.equals("removeWork")) {
                throw new Away("storage");
            }
        };
        worker(tasks);

        assertThat(result(start(Duration.ofSeconds(3)))).isEqualTo(Outcome.published());
        assertThat(tasks.refused).isEmpty();
    }

    /** Gap 5, and the rule about repeated events: Temporal may have forgotten the first run. */
    @Test
    void aClipThatNeedsNothingIsLeftAlone() throws Exception {
        var tasks = new FakeTasks();
        tasks.answer = new Start(false, null, null, "already-published", 0, 0);
        worker(tasks);

        assertThat(result(start(Duration.ofMinutes(1)))).isEqualTo(Outcome.nothingToDo("already-published"));
        assertThat(tasks.log).containsExactly("+ ask", "- ask");
    }

    /** Gap 6. */
    @Test
    void aRefusedPieceStopsTheOthersBeforeAnythingIsRemoved() throws Exception {
        var tasks = new FakeTasks();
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
        var run = start(Duration.ofMinutes(1));
        try {
            assertThat(result(run)).isEqualTo(Outcome.refused(Reason.DAMAGED));
        } finally {
            never.countDown();
        }
        assertThat(tasks.times.get("piece-480p-0")).as("tries of the refused piece").hasValue(3);
        assertThat(tasks.refused).containsExactly(Reason.DAMAGED);
        int removed = at(tasks, "+ removeAll");
        assertThat(tasks.log.subList(removed, tasks.log.size())).as("nothing else begins, or ends late")
                .containsExactly("+ removeAll", "- removeAll", "+ reportRefused", "- reportRefused");
        assertThat(tasks.reported.steps()).extracting(Processing.Step::state).containsExactly(StepState.DONE, StepState.DONE,
                StepState.DONE, StepState.FAILED, StepState.WAITING);
        assertThat(tasks.reported.qualities().get(1).pieces().getFirst()).as("the refused piece")
                .isEqualTo(new Processing.Piece(PieceState.WAITING, 3));
        assertThat(tasks.reported.qualities().getFirst().pieces().getFirst()).as("one that was called off")
                .isEqualTo(new Processing.Piece(PieceState.WAITING, 1));
        assertThat(tasks.reported.pieces().tries()).as("every start is in the report").isEqualTo(tasks.transcoded.get());
        replays(run);
    }

    /** While storage is away its tasks wait for the next try: they have to be called off as well. */
    @Test
    void whatWaitsForItsNextTryIsCalledOffToo() throws Exception {
        var tasks = new FakeTasks();
        tasks.before = (task, time) -> {
            if (task.equals("removeAll")) {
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

        assertThat(result(start(Duration.ofMinutes(1)))).isEqualTo(Outcome.refused(Reason.TOO_DEMANDING));
        int removed = at(tasks, "+ removeAll");
        assertThat(tasks.log.subList(removed, tasks.log.size())).noneMatch(l -> l.contains("piece"));
    }

    /** What waits for its next try is called off without a word from it: how often it was started isn't forgotten. */
    @Test
    void aRefusedClipKeepsItsTries() throws Exception {
        var tasks = new FakeTasks();
        tasks.pieces = 4;
        tasks.during = (task, time) -> {
            if (task.equals("piece-720p-0")) {
                Thread.sleep(time < 3 ? 0 : 1500);          // the others failed for the third time a while ago, and wait for 4 s
                throw new Unusable(Reason.DAMAGED);
            }
            if (task.startsWith("piece-480p")) {
                throw new OurFault("no space left");
            }
        };
        worker(tasks);
        var run = start(Duration.ofMinutes(1), Duration.ofSeconds(30));

        assertThat(result(run)).isEqualTo(Outcome.refused(Reason.DAMAGED));
        assertThat(tasks.reported.pieces()).isEqualTo(new Processing.Pieces(12, 7, tasks.transcoded.get()));
        assertThat(tasks.reported.qualities().get(1).pieces()).as("what had failed, and was waiting")
                .containsOnly(new Processing.Piece(PieceState.WAITING, 3));
        replays(run);
    }

    /** One kill may be anybody's doing. Five of the same task are its file's, and each takes others with it. */
    @Test
    void aTaskThatIsKilledAgainAndAgainIsTooDemanding() throws Exception {
        var tasks = new FakeTasks();
        tasks.during = (task, time) -> {
            if (task.equals("piece-480p-0")) {
                throw new Killed("piece was killed");
            }
        };
        worker(tasks);
        var run = start(Duration.ofMinutes(1));

        assertThat(result(run)).isEqualTo(Outcome.refused(Reason.TOO_DEMANDING));
        assertThat(tasks.times.get("piece-480p-0")).hasValue(5);
        assertThat(tasks.reported.qualities().get(1).pieces().getFirst()).isEqualTo(new Processing.Piece(PieceState.WAITING, 5));
        replays(run);
    }

    @Test
    void cuttingThatIsKilledAgainAndAgainToo() throws Exception {
        var tasks = new FakeTasks();
        tasks.before = (task, time) -> {
            if (task.equals("cut")) {
                throw new Killed("cut was killed");
            }
        };
        worker(tasks);

        assertThat(result(start(Duration.ofMinutes(1)))).isEqualTo(Outcome.refused(Reason.TOO_DEMANDING));
        assertThat(tasks.times.get("cut")).hasValue(5);
    }

    /** Four kills, and eight full disks in between, and storage away: nobody is refused for that. */
    @Test
    void killsAreCountedApartFromEverythingElse() throws Exception {
        var tasks = new FakeTasks();
        tasks.during = (task, time) -> {
            if (task.equals("piece-480p-0") && time <= 16) {
                throw time % 4 == 0 ? new Killed("piece was killed") : time % 4 == 1 ? new Away("storage")
                        : new OurFault("no space left");
            }
        };
        worker(tasks);
        var run = start(Duration.ofMinutes(1));

        assertThat(result(run)).isEqualTo(Outcome.published());
        assertThat(tasks.times.get("piece-480p-0")).hasValue(17);
        assertThat(run.query("view", ProcessClip.View.class).lost()).as("no worker died").isZero();
    }

    /** What a worker with yesterday's code noted. */
    @Test
    void notesFromBeforeKillsWereCountedCanBeRead() {
        var before = DefaultDataConverter.STANDARD_INSTANCE.toPayloads(Map.of("task", "cut", "begun", 2, "refused", 1, "unstored", 1));
        assertThat(DefaultDataConverter.STANDARD_INSTANCE.fromPayloads(0, before, Attempt.Notes.class, Attempt.Notes.class))
                .isEqualTo(new Attempt.Notes("cut", 2, 1, 1, 0, null, null));
    }

    @Test
    void theChecksWordIsFinal() throws Exception {
        var tasks = new FakeTasks();
        tasks.before = (task, time) -> {
            if (task.equals("check")) {
                throw new Unusable(Reason.NOT_A_VIDEO);
            }
        };
        worker(tasks);

        assertThat(result(start(Duration.ofMinutes(1)))).isEqualTo(Outcome.refused(Reason.NOT_A_VIDEO));
        assertThat(tasks.times.get("check")).hasValue(1);
        assertThat(tasks.reported.pieces()).isNull();
        assertThat(tasks.reported.steps().get(1).state()).isEqualTo(StepState.FAILED);
    }

    @Test
    void atMostTwelveTasksWaitOrRun() throws Exception {
        var tasks = new FakeTasks();
        var go = new CountDownLatch(1);
        tasks.during = (task, time) -> FakeTasks.await(go);
        worker(tasks);
        var run = start(Duration.ofMinutes(1));
        try {
            Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> tasks.transcoded.get() == 3 && pending(run) == 12);
        } finally {
            go.countDown();
        }
        assertThat(result(run)).isEqualTo(Outcome.published());
    }

    private static int pending(WorkflowStub run) {
        return service.blockingStub().describeWorkflowExecution(DescribeWorkflowExecutionRequest.newBuilder()
                .setNamespace(Infra.FAKES).setExecution(run.getExecution()).build()).getPendingActivitiesCount();
    }

    /** Another worker carries on with what the first one's run wrote down, and only what was running is done again. */
    @Test
    void anotherWorkerGoesOnWhereTheFirstOneStopped() throws Exception {
        var first = new FakeTasks();
        var never = new CountDownLatch(1);
        first.during = (task, time) -> {
            if (first.transcoded.get() > 7) {
                FakeTasks.await(never);
            }
        };
        var dying = worker(first);
        var run = start(Duration.ofMinutes(1));
        Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> first.transcoded.get() >= 10);
        dying.shutdownNow();
        assertThat(dying.isShutdown()).isTrue();

        var second = new FakeTasks();
        worker(second);
        assertThat(result(run)).isEqualTo(Outcome.published());
        never.countDown();

        assertThat(second.times).doesNotContainKeys("ask", "check", "cut");
        int all = first.transcoded.get() + second.transcoded.get();
        assertThat(all).as("at most the 3 that were running are done twice").isBetween(PIECES + 1, PIECES + 3);
        assertThat(second.reported.pieces()).isEqualTo(new Processing.Pieces(45, 45, all));
        assertThat(second.reported.qualities()).flatExtracting(Processing.QualityPieces::pieces)
                .allSatisfy(p -> assertThat(p.state()).isEqualTo(PieceState.DONE));
        replays(run);
    }

    /** A bug refuses nobody's clip: the run fails, and one that failed may be started again. */
    @Test
    void aBugFailsTheRunOnly() {
        var tasks = new FakeTasks();
        tasks.before = (task, time) -> {
            if (task.equals("playlists")) {
                throw Failures.bug("video-service refused the call with 400");
            }
        };
        worker(tasks);
        assertThatThrownBy(() -> result(start(Duration.ofMinutes(1)))).isInstanceOf(WorkflowFailedException.class);
        assertThat(tasks.refused).isEmpty();
    }

    /** What failed five times fails again: without this it would be tried for ever, with all its transcoding. */
    @Test
    void theSixthRunDoesNoWork() throws Exception {
        var tasks = new FakeTasks();
        tasks.answer = new Start(true, "tomas", Instant.now(), null, 1, 6);
        worker(tasks);
        var run = start(Duration.ofMinutes(1));

        assertThat(result(run)).isEqualTo(Outcome.refused(Reason.GAVE_UP));
        assertThat(tasks.log).containsExactly("+ ask", "- ask", "+ removeAll", "- removeAll", "+ reportRefused",
                "- reportRefused");
        assertThat(tasks.reported.steps().get(1).state()).isEqualTo(StepState.FAILED);
        replays(run);

        tasks.answer = new Start(true, "tomas", Instant.now(), null, 1, 5);
        assertThat(result(start(Duration.ofMinutes(1)))).as("the fifth is a run like any other").isEqualTo(Outcome.published());
    }

    /** A run that another worker began before {@code start} said more: its answer had neither a size nor a count. */
    @Test
    void runsThatWereUnderWayGoOn() throws Exception {
        try (var file = getClass().getResourceAsStream("/before-runs-were-counted.json")) {
            WorkflowReplayer.replayWorkflowExecution(new String(file.readAllBytes(), StandardCharsets.UTF_8), ProcessClipRun.class);
        }
    }

    /** 5 GB at 5 MB/s are 1,000 s, and the step has work to do besides. */
    @Test
    void aLargeFileHasTimeToArrive() throws Exception {
        var tasks = new FakeTasks();
        worker(tasks);
        var run = start(Duration.ofHours(5));
        result(run);
        var limits = client.fetchHistory(run.getExecution().getWorkflowId()).getEvents().stream()
                .filter(HistoryEvent::hasActivityTaskScheduledEventAttributes)
                .map(HistoryEvent::getActivityTaskScheduledEventAttributes)
                .collect(Collectors.toMap(a -> a.getActivityType().getName(), a -> a.getStartToCloseTimeout().getSeconds(),
                        (one, same) -> one));
        assertThat(limits.get("Check")).isGreaterThanOrEqualTo(1000 + 30);
        assertThat(limits.get("Cut")).isGreaterThanOrEqualTo(1000 + 2 * 3600);
        assertThat(limits.get("Transcode")).as("from one chunk, which may be all of it").isGreaterThanOrEqualTo(1000 + 70);
    }

    /** A full disk isn't the file's fault, however often it happens. */
    @Test
    void whatGoesWrongOnOurSideIsTriedAgain() throws Exception {
        var tasks = new FakeTasks();
        tasks.before = (task, time) -> {
            if (List.of("check", "cut").contains(task) && time <= 4) {
                throw new OurFault("no space left");
            }
        };
        tasks.during = (task, time) -> {
            if (task.equals("piece-480p-2") && time <= 4) {
                throw new OurFault("no space left");
            }
        };
        worker(tasks);
        assertThat(result(start(Duration.ofMinutes(1)))).isEqualTo(Outcome.published());
        assertThat(tasks.reported.qualities().get(1).pieces().get(2).tries()).isEqualTo(5);
    }

    /** video-service doesn't want it any more (404, 409): what nobody will ever show doesn't stay behind. */
    @Test
    void whatNobodyWantsIsTakenBack() {
        var tasks = new FakeTasks();
        tasks.before = (task, time) -> {
            if (task.equals("reportPublished")) {
                throw Failures.unwanted("video-service refused the call with 409");
            }
        };
        worker(tasks);
        assertThatThrownBy(() -> result(start(Duration.ofMinutes(1)))).isInstanceOf(WorkflowFailedException.class);
        assertThat(at(tasks, "- removeAll")).isGreaterThan(at(tasks, "+ reportPublished"));
        assertThat(tasks.refused).isEmpty();
    }

    /** Any other answer may hide that it was published the first time: then its files have to stay. */
    @Test
    void aClipThatMayBePublishedKeepsItsFiles() {
        var tasks = new FakeTasks();
        tasks.before = (task, time) -> {
            if (task.equals("reportPublished")) {
                throw Failures.bug("video-service refused the call with 401");
            }
        };
        worker(tasks);
        assertThatThrownBy(() -> result(start(Duration.ofMinutes(1)))).isInstanceOf(WorkflowFailedException.class);
        assertThat(tasks.log).noneMatch(l -> l.contains("removeAll"));
    }

    /** Today's code has to be able to carry on with this history; only names and numbers are in it. */
    private static void replays(WorkflowStub run) throws Exception {
        var history = client.fetchHistory(run.getExecution().getWorkflowId());
        WorkflowReplayer.replayWorkflowExecution(history, ProcessClipRun.class);
        assertThat(history.toJson(false).length()).isLessThan(400_000);
    }
}
