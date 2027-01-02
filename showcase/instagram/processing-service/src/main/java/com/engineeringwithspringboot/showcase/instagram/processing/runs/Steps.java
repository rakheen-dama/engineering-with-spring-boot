package com.engineeringwithspringboot.showcase.instagram.processing.runs;

import com.engineeringwithspringboot.showcase.instagram.processing.draft.Attempt.Notes;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.Order;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.Stage;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PrepareMedia.View;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Fact;
import com.fasterxml.jackson.annotation.JsonValue;
import io.temporal.api.enums.v1.PendingActivityState;
import io.temporal.api.workflow.v1.PendingActivityInfo;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The answer of {@code GET /api/drafts/{draftId}/steps} (contracts/openapi/public-api.yaml): what the run knows about itself, with
 * what Temporal knows about the tasks that aren't finished. Nothing in it comes from this instance's memory.
 */
record Steps(Step step, Pieces pieces, Trouble trouble, List<Fact> facts) {

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(ZoneOffset.UTC);

    /** {@code WAITING}: for a free slot. */
    enum Step { WAITING, CHECKING, CUTTING, MAKING, PUBLISHING, FINISHED;

        @JsonValue
        String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** {@code tries}: how often ffmpeg was started on a piece. */
    record Pieces(int total, int done, int tries) {
    }

    /** Who isn't answering; {@code nextTryAt}: null while it is being tried. */
    record Trouble(String what, Instant nextTryAt) {
    }

    /** A task that isn't finished. */
    private record Task(boolean begun, Notes notes, Instant nextTryAt) {

        static Task of(PendingActivityInfo info) {
            boolean running = info.getState() != PendingActivityState.PENDING_ACTIVITY_STATE_SCHEDULED;
            return new Task(running || info.getAttempt() > 1, Notes.of(info), running || !info.hasNextAttemptScheduleTime() ? null
                    : Instant.ofEpochSecond(info.getNextAttemptScheduleTime().getSeconds(), info.getNextAttemptScheduleTime().getNanos()));
        }
    }

    static Steps of(Runs.Seen seen) {
        var view = seen.view();
        // The run was asked after Temporal, so it may know of a task's end that Temporal's list doesn't have yet.
        var tasks = seen.tasks().getPendingActivitiesList().stream().map(Task::of)
                .filter(t -> t.notes().task() == null || !view.ended().contains(t.notes().task())).toList();
        var pieces = view.pieces() == 0 ? null : new Pieces(view.pieces(), view.done(),
                view.tries() + tasks.stream().mapToInt(t -> t.notes().begun()).sum());
        var trouble = trouble(tasks);
        return new Steps(step(view, tasks), pieces, trouble, facts(view.order(), pieces, view.lost(), trouble));
    }

    private static Step step(View view, List<Task> tasks) {
        boolean underWay = view.pieces() > 0 || view.stage().compareTo(Stage.PUBLISHING) >= 0;
        return !underWay && !tasks.isEmpty() && tasks.stream().noneMatch(Task::begun) ? Step.WAITING
                : Step.valueOf(view.stage().name());
    }

    private static Trouble trouble(List<Task> tasks) {
        var away = tasks.stream().filter(t -> t.notes().away() != null).toList();
        if (away.isEmpty()) {
            return null;
        }
        boolean now = away.stream().anyMatch(t -> t.nextTryAt() == null);
        return new Trouble(away.getFirst().notes().away(), now ? null : away.stream().map(Task::nextTryAt).min(Comparator.naturalOrder()).orElseThrow());
    }

    private static List<Fact> facts(Order order, Pieces pieces, int lost, Trouble trouble) {
        var facts = new ArrayList<Fact>();
        if (order.heardAt() == null) {
            facts.add(new Fact("announced", "Nobody announced this file: found by asking"));
        } else if (order.completedAt() != null) {
            var after = Duration.between(order.completedAt(), order.heardAt());
            facts.add(new Fact("announced", String.format(Locale.ROOT, "Storage announced the file %.1f s after it was complete",
                    Math.max(0, after.toMillis()) / 1000.0)));
        }
        if (pieces != null && lost > 0) {
            facts.add(new Fact("pieces", pieces.total() + " pieces, " + pieces.tries() + " tries: "
                    + (lost == 1 ? "one was" : lost + " were") + " running when a worker died"));
        }
        if (trouble != null) {
            facts.add(new Fact("waiting-for", (trouble.what().equals("storage") ? "Storage" : trouble.what()) + " isn't answering; "
                    + (trouble.nextTryAt() == null ? "trying again now" : "next try at " + CLOCK.format(trouble.nextTryAt()))));
        }
        return facts;
    }
}
