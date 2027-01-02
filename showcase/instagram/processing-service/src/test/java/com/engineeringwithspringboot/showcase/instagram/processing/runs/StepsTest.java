package com.engineeringwithspringboot.showcase.instagram.processing.runs;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.processing.draft.Attempt.Notes;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.Order;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.Stage;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.View;
import com.engineeringwithspringboot.showcase.instagram.processing.runs.Steps.Step;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Fact;
import com.google.protobuf.Timestamp;
import io.temporal.api.enums.v1.PendingActivityState;
import io.temporal.api.workflow.v1.PendingActivityInfo;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionResponse;
import io.temporal.common.converter.DefaultDataConverter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** What the page is told, from what the run and Temporal know. Temporal is asked first: a task may have ended in between. */
class StepsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant COMPLETE = Instant.parse("2027-01-02T09:14:31.427Z");
    private static final Order ORDER = new Order("x", COMPLETE, COMPLETE.plusMillis(5_120), Duration.ZERO, Duration.ZERO);

    private static PendingActivityInfo running(Notes notes) {
        return PendingActivityInfo.newBuilder().setState(PendingActivityState.PENDING_ACTIVITY_STATE_STARTED).setAttempt(1)
                .setHeartbeatDetails(DefaultDataConverter.STANDARD_INSTANCE.toPayloads(notes).orElseThrow()).build();
    }

    /** It failed before, and waits for its next try. */
    private static PendingActivityInfo waiting(String task, String away) {
        var at = Instant.parse("2027-01-02T09:16:40Z");
        return PendingActivityInfo.newBuilder().setState(PendingActivityState.PENDING_ACTIVITY_STATE_SCHEDULED).setAttempt(4)
                .setNextAttemptScheduleTime(Timestamp.newBuilder().setSeconds(at.getEpochSecond()))
                .setHeartbeatDetails(DefaultDataConverter.STANDARD_INSTANCE.toPayloads(new Notes(task, 1, 0, 0, 0, away, 0, 0)).orElseThrow()).build();
    }

    private static final PendingActivityInfo NOT_BEGUN = PendingActivityInfo.newBuilder().setAttempt(1)
            .setState(PendingActivityState.PENDING_ACTIVITY_STATE_SCHEDULED).build();

    private static Steps steps(View view, PendingActivityInfo... tasks) {
        return Steps.of(new Runs.Seen(DescribeWorkflowExecutionResponse.newBuilder().addAllPendingActivities(List.of(tasks)).build(), view));
    }

    private static View view(Stage stage, int pieces, int done, int tries, int lost, String... ended) {
        return new View(ORDER, "ben", stage, pieces, done, tries, lost, Set.of(ended));
    }

    /** contracts/examples/steps.json and steps-trouble.json */
    @Test
    void asTheContractsExamplesSayIt() throws IOException {
        var making = steps(view(Stage.MAKING, 45, 12, 13, 0, "check", "cut"), running(new Notes("piece-720p-4", 1, 0, 0, 0, null, 0, 0)), NOT_BEGUN);
        assertThat(JSON.writeValueAsString(making)).isEqualTo(JSON.readTree(Files.readString(Path.of("../contracts/examples/steps.json"))).toString());

        var trouble = steps(new View(new Order("x", null, COMPLETE, Duration.ZERO, Duration.ZERO), "ben", Stage.PUBLISHING, 45, 45, 45, 0, Set.of()),
                waiting("ready", "post-service").toBuilder().setHeartbeatDetails(DefaultDataConverter.STANDARD_INSTANCE
                        .toPayloads(new Notes("ready", 0, 0, 0, 0, "post-service", 0, 0)).orElseThrow()).build());
        var expected = JSON.readTree(Files.readString(Path.of("../contracts/examples/steps-trouble.json")));
        assertThat(JSON.writeValueAsString(trouble).replace("40Z", "40.000Z")).isEqualTo(expected.toString());
    }

    @Test
    void whoeverWaitsForASlotIsToldSo() {
        assertThat(steps(view(Stage.MAKING, 0, 0, 0, 0), NOT_BEGUN).step()).as("a photo").isEqualTo(Step.WAITING);
        assertThat(steps(view(Stage.CHECKING, 0, 0, 0, 0), NOT_BEGUN).step()).as("a video").isEqualTo(Step.WAITING);
        assertThat(steps(view(Stage.CHECKING, 0, 0, 0, 0), running(Notes.NONE)).step()).isEqualTo(Step.CHECKING);
        assertThat(steps(view(Stage.MAKING, 0, 0, 0, 0), waiting("photo", "storage")).step()).as("it has begun before").isEqualTo(Step.MAKING);
        assertThat(steps(view(Stage.MAKING, 45, 0, 0, 0), NOT_BEGUN).step()).as("its turn comes again and again").isEqualTo(Step.MAKING);
        assertThat(steps(view(Stage.PUBLISHING, 0, 0, 0, 0), NOT_BEGUN).step()).as("there is always room for talking").isEqualTo(Step.PUBLISHING);
        assertThat(steps(view(Stage.FINISHED, 45, 45, 45, 0)).step()).isEqualTo(Step.FINISHED);
        assertThat(steps(view(Stage.MAKING, 0, 0, 0, 0), NOT_BEGUN).pieces()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"piece-720p-0", "sound", "cut", "check"})
    void whatIsDoneWaitsForNobody(String task) {
        var steps = steps(view(Stage.MAKING, 45, 1, 1, 0, "piece-720p-0", "sound", "cut", "check"), waiting(task, "storage"));
        assertThat(steps.trouble()).isNull();
        assertThat(steps.pieces().tries()).as("and isn't counted twice").isEqualTo(1);
    }

    @Test
    void whatItIsWaitingFor() {
        var steps = steps(view(Stage.MAKING, 45, 1, 1, 0), waiting("piece-720p-1", "storage"));
        assertThat(steps.trouble()).isEqualTo(new Steps.Trouble("storage", Instant.parse("2027-01-02T09:16:40Z")));
        assertThat(steps.facts()).contains(new Fact("waiting-for", "Storage isn't answering; next try at 09:16:40"));
        var now = steps(view(Stage.MAKING, 0, 0, 0, 0), running(new Notes("photo", 0, 0, 0, 0, "storage", 0, 0)));
        assertThat(now.trouble().nextTryAt()).isNull();
        assertThat(now.facts()).contains(new Fact("waiting-for", "Storage isn't answering; trying again now"));
        var oneOfTwo = steps(view(Stage.MAKING, 45, 1, 1, 0), waiting("piece-720p-1", "storage"),
                running(new Notes("piece-480p-1", 1, 0, 1, 0, "storage", 0, 0)));
        assertThat(oneOfTwo.trouble()).as("one is being tried, another waits").isEqualTo(new Steps.Trouble("storage", null));
    }

    @Test
    void whatADeadWorkerCost() {
        assertThat(steps(view(Stage.FINISHED, 45, 45, 46, 1)).facts())
                .contains(new Fact("pieces", "45 pieces, 46 tries: one was running when a worker died"));
        assertThat(steps(view(Stage.FINISHED, 45, 45, 47, 2)).facts())
                .contains(new Fact("pieces", "45 pieces, 47 tries: 2 were running when a worker died"));
    }

    @Test
    void aFileNobodyAnnounced() {
        var found = new View(new Order("x", COMPLETE, null, Duration.ZERO, Duration.ZERO), "ben", Stage.MAKING, 0, 0, 0, 0, Set.of());
        assertThat(steps(found).facts()).containsExactly(new Fact("announced", "Nobody announced this file: found by asking"));
    }
}
