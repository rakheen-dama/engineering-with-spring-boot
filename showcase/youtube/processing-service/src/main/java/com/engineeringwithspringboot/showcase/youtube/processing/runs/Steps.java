package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import com.engineeringwithspringboot.showcase.youtube.processing.clip.Attempt.Notes;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ProcessClip.Order;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ProcessClip.View;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ProcessClipRun;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.Piece;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.PieceState;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.Pieces;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.QualityPieces;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.State;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.Step;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.StepState;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Fact;
import io.temporal.api.enums.v1.PendingActivityState;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.api.workflow.v1.PendingActivityInfo;
import io.temporal.common.converter.DefaultDataConverter;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The answer of {@code GET /api/clips/{id}/steps} (contracts/openapi/public-api.yaml): what the run knows about itself, with
 * what Temporal knows about the tasks that aren't finished. Nothing in it comes from this instance's memory but how often
 * storage repeated itself.
 */
record Steps(String workflowId, State state, List<Step> steps, Pieces pieces, List<QualityPieces> qualities, Trouble trouble,
             List<Fact> facts) {

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);

    /** Who isn't answering; {@code nextTryAt}: null while it is being tried. */
    record Trouble(String what, Instant since, Instant nextTryAt) {
    }

    /** A task that isn't finished. */
    private record Task(boolean running, Notes notes, Instant nextTryAt) {

        /** Those that haven't begun yet have no notes, and nothing to say. */
        static void add(PendingActivityInfo info, Map<String, Task> all) {
            var task = of(info);
            if (task.notes().task() != null) {
                all.put(task.notes().task(), task);
            }
        }

        private static Task of(PendingActivityInfo info) {
            boolean running = info.getState() != PendingActivityState.PENDING_ACTIVITY_STATE_SCHEDULED;
            var notes = !info.hasHeartbeatDetails() ? Notes.NONE : Optional.ofNullable(DefaultDataConverter.STANDARD_INSTANCE
                    .fromPayloads(0, Optional.of(info.getHeartbeatDetails()), Notes.class, Notes.class)).orElse(Notes.NONE);
            return new Task(running, notes, running || !info.hasNextAttemptScheduleTime() ? null
                    : Instant.ofEpochSecond(info.getNextAttemptScheduleTime().getSeconds(), info.getNextAttemptScheduleTime().getNanos()));
        }
    }

    static Steps of(Runs.Seen seen, int repeats) {
        var tasks = new HashMap<String, Task>();
        seen.tasks().getPendingActivitiesList().forEach(info -> Task.add(info, tasks));
        boolean running = seen.tasks().getWorkflowExecutionInfo().getStatus()
                == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING;
        var run = seen.view().processing();
        tasks.keySet().removeIf(task -> done(task, seen.view()));
        var qualities = run.qualities().stream().map(q -> new QualityPieces(q.name(), withTasks(q, tasks))).toList();
        var pieces = Processing.sum(qualities);
        var trouble = trouble(tasks.values());
        return new Steps(run.workflowId(), running ? State.RUNNING : State.FINISHED, run.steps(), pieces, qualities, trouble,
                facts(seen.view().order(), repeats, pieces, seen.view().lost(), trouble));
    }

    /** The run was asked after Temporal, so it may know of a task's end that Temporal's list doesn't have yet. */
    private static boolean done(String task, View view) {
        var run = view.processing();
        for (var quality : run.qualities()) {
            for (int i = 0; i < quality.pieces().size(); i++) {
                if (task.equals(ProcessClipRun.pieceTask(quality.name(), i))) {
                    return quality.pieces().get(i).state() == PieceState.DONE;
                }
            }
        }
        return view.ended().contains(task) || run.steps().stream().anyMatch(s -> s.state() == StepState.DONE
                && task.equals(switch (s.step()) {
                    case CHECKED -> "check";
                    case CUT -> "cut";
                    case PUBLISHED -> "playlists";
                    default -> "";
                }));
    }

    private static List<Piece> withTasks(QualityPieces quality, Map<String, Task> tasks) {
        var pieces = new ArrayList<Piece>();
        for (int i = 0; i < quality.pieces().size(); i++) {
            var piece = quality.pieces().get(i);
            var task = piece.state() == PieceState.DONE ? null : tasks.get(ProcessClipRun.pieceTask(quality.name(), i));
            pieces.add(task == null ? piece
                    : new Piece(task.running() ? PieceState.RUNNING : PieceState.WAITING, task.notes().begun()));
        }
        return pieces;
    }

    private static Trouble trouble(Collection<Task> tasks) {
        var away = tasks.stream().filter(t -> t.notes().away() != null).toList();
        return away.stream().min(Comparator.comparing(t -> t.notes().since())).map(first -> new Trouble(first.notes().away(),
                first.notes().since(), away.stream().map(Task::nextTryAt).filter(t -> t != null).min(Comparator.naturalOrder())
                .orElse(null))).orElse(null);
    }

    private static List<Fact> facts(Order order, int repeats, Pieces pieces, int lost, Trouble trouble) {
        var facts = new ArrayList<Fact>();
        if (order.heardAt() == null) {
            facts.add(new Fact("announced", "nobody announced this file: found by asking video-service"));
        } else if (order.completedAt() != null) {
            var after = Duration.between(order.completedAt(), order.heardAt());
            facts.add(new Fact("announced", String.format(Locale.ROOT, "storage announced the file %.1f s after it was complete",
                    Math.max(0, after.toMillis()) / 1000.0)));
        }
        if (repeats > 0) {
            facts.add(new Fact("announced-again", "announced again " + (repeats == 1 ? "once" : repeats + " times")
                    + ": already under way, ignored"));
        }
        if (pieces != null) {
            facts.add(new Fact("pieces", pieces.total() + " pieces, " + pieces.tries() + " tries" + (lost == 0 ? ""
                    : ": " + lost + (lost == 1 ? " was" : " were") + " running when a worker died")));
        }
        if (trouble != null) {
            facts.add(new Fact("waiting-for", trouble.what() + " isn't answering; "
                    + (trouble.nextTryAt() == null ? "trying again now" : "the next try is at " + CLOCK.format(trouble.nextTryAt()))));
        }
        return facts;
    }
}
