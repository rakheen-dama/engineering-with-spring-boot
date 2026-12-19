package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.processing.clip.Attempt.Notes;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ProcessClip.Order;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ProcessClip.View;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.Piece;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.PieceState;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.QualityPieces;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.State;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.Step;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.StepName;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.StepState;
import io.temporal.api.enums.v1.PendingActivityState;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.api.workflow.v1.PendingActivityInfo;
import io.temporal.api.workflow.v1.WorkflowExecutionInfo;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionResponse;
import io.temporal.common.converter.DefaultDataConverter;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Temporal is asked about the tasks first and the run second: a task may have ended in between. */
class StepsTest {

    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");

    /** The run: piece 0 is done, piece 1 isn't; the sound is done, the still isn't. */
    private static Steps steps(String... tasksThatWaitForStorage) {
        var tasks = DescribeWorkflowExecutionResponse.newBuilder().setWorkflowExecutionInfo(WorkflowExecutionInfo.newBuilder()
                .setStatus(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING));
        for (var task : tasksThatWaitForStorage) {
            tasks.addPendingActivities(PendingActivityInfo.newBuilder().setActivityId(task)
                    .setState(PendingActivityState.PENDING_ACTIVITY_STATE_SCHEDULED).setHeartbeatDetails(DefaultDataConverter
                            .STANDARD_INSTANCE.toPayloads(new Notes(task, 1, 0, 0, 0, "storage", NOW)).orElseThrow()));
        }
        var run = Arrays.stream(StepName.values()).map(s -> new Step(s, s.compareTo(StepName.TRANSCODED) < 0 ? StepState.DONE
                : s == StepName.TRANSCODED ? StepState.RUNNING : StepState.WAITING, null, null)).toList();
        var pieces = List.of(new Piece(PieceState.DONE, 1), new Piece(PieceState.WAITING, 0));
        return Steps.of(new Runs.Seen(tasks.build(), new View(new Order("x", NOW, NOW, Duration.ZERO, Duration.ZERO), "tomas",
                new Processing("process-x", State.RUNNING, run, null, List.of(new QualityPieces("720p", pieces))),
                Set.of("sound"), 0)), 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"piece-720p-0", "sound", "cut", "check"})
    void whatIsDoneWaitsForNobody(String task) {
        var steps = steps(task);
        assertThat(steps.trouble()).isNull();
        assertThat(steps.facts()).extracting("key").doesNotContain("waiting-for");
    }

    @ParameterizedTest
    @ValueSource(strings = {"piece-720p-1", "still", "playlists", "reportPublished", "removeAll"})
    void whatIsntDoneDoes(String task) {
        assertThat(steps(task).trouble().what()).isEqualTo("storage");
        assertThat(steps("piece-720p-0", task).trouble()).isNotNull();
    }

    @Test
    void aPieceKeepsItsTries() {
        assertThat(steps("piece-720p-0", "piece-720p-1").pieces()).isEqualTo(new Processing.Pieces(2, 1, 2));
    }
}
