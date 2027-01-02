package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Unusable;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Away;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Interrupted;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Killed;
import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import io.temporal.api.workflow.v1.PendingActivityInfo;
import io.temporal.client.ActivityCanceledException;
import io.temporal.client.ActivityCompletionException;
import io.temporal.common.converter.DefaultDataConverter;
import io.temporal.failure.ApplicationFailure;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One try of one task. While the work runs, it tells Temporal every second that it is alive; when Temporal answers that the
 * task was called off, or this worker is stopping, the work is interrupted, which kills its ffmpeg. With the sign of life go
 * a few {@link Notes}, which the next try finds again, on whatever worker it is, and which {@code steps} shows.
 */
public final class Attempt {

    private static final Logger log = LoggerFactory.getLogger(Attempt.class);

    /** How often a task may be refused by ffmpeg, or ended by one of our limits, before the file is refused. */
    private static final int TRIES = 3;

    /** How often a task may be killed. Once is an accident; each time it may take other drafts' tasks with it. */
    private static final int KILLS = 5;

    /**
     * How often our own trouble may come back in a task while others of its kind get through: then it is this file's, whatever it looks
     * like, and it would take the slot from everybody's for a day. What everybody meets, and a full disk, is waited for.
     */
    private static final int FAULTS = 5;
    private static final Set<String> IN_A_SLOT = Set.of("photo", "check", "cut", "piece", "sound", "stills");
    /** When the last task of each kind got through here. */
    private static final Map<String, Long> GOT_THROUGH = new ConcurrentHashMap<>();

    /**
     * What is worth knowing about the tries so far.
     *
     * @param task     which task this is: Temporal itself knows it only by a number
     * @param begun    how often transcoding was started: not the tries that never got that far because storage was away
     * @param refused  how often the file was refused
     * @param unstored how often it was transcoded, or nearly, and something on our side went wrong
     * @param killed   how often it was killed, whether it had begun or not; those that had are in {@code unstored} as well
     * @param away     what didn't answer; null when nothing is away
     * @param faults   how often our own trouble came back though others had got through since {@code faultAt}
     * @param faultAt  when we last had trouble of our own with it; 0: never
     */
    public record Notes(String task, int begun, int refused, int unstored, int killed, String away, int faults, long faultAt) {

        public static final Notes NONE = new Notes(null, 0, 0, 0, 0, null, 0, 0);

        /** Those of a task that isn't finished, as Temporal has them. */
        public static Notes of(PendingActivityInfo info) {
            return !info.hasHeartbeatDetails() ? NONE : Optional.ofNullable(DefaultDataConverter.STANDARD_INSTANCE
                    .fromPayloads(0, Optional.of(info.getHeartbeatDetails()), Notes.class, Notes.class)).orElse(NONE);
        }

        Notes begin() {
            return new Notes(task, begun + 1, refused, unstored, killed, null, faults, faultAt);
        }

        Notes answered() {
            return new Notes(task, begun, refused, unstored, killed, null, faults, faultAt);
        }

        Notes refusedAgain() {
            return new Notes(task, begun, refused + 1, unstored, killed, null, faults, faultAt);
        }

        Notes failed(boolean transcoded, boolean alone) {
            return new Notes(task, begun, refused, unstored + (transcoded ? 1 : 0), killed, null, faults + (alone ? 1 : 0), System.currentTimeMillis());
        }

        Notes killedAgain(boolean transcoded) {
            return new Notes(task, begun, refused, unstored + (transcoded ? 1 : 0), killed + 1, null, faults, faultAt);
        }

        Notes without(String what, boolean transcoded) {
            return new Notes(task, begun, refused, unstored + (transcoded ? 1 : 0), killed, what, faults, faultAt);
        }
    }

    private final ActivityExecutionContext context;
    private final Thread worker = Thread.currentThread();
    private final int lost;
    private Notes notes;
    private boolean begun;
    private boolean full;
    private boolean over;
    private ActivityCompletionException stopped;

    private Attempt(String task, ActivityExecutionContext context) {
        this.context = context;
        var last = context.getLastHeartbeatDetails(Notes.class).orElse(Notes.NONE);
        this.notes = new Notes(task, last.begun(), last.refused(), last.unstored(), last.killed(), last.away(), last.faults(), last.faultAt());
        this.lost = notes.begun() - notes.refused() - notes.unstored();
    }

    static <T> T of(String task, Function<Attempt, T> work) {
        var attempt = new Attempt(task, Activity.getExecutionContext());
        var beat = Thread.ofVirtual().start(attempt::beat);
        try {
            var done = work.apply(attempt);
            GOT_THROUGH.put(attempt.kind(), System.currentTimeMillis());
            return done;
        } catch (Interrupted e) {
            throw attempt.why();
        } catch (Unusable e) {
            throw attempt.refuse(e.reason());
        } catch (Away e) {
            attempt.note(n -> n.without(e.what(), attempt.begun));
            throw Failures.tryAgain(e.getMessage());
        } catch (ApplicationFailure | ActivityCompletionException e) {
            throw e;
        } catch (Killed e) {
            attempt.note(n -> n.killedAgain(attempt.begun));
            if (attempt.notes.killed() >= KILLS) {
                throw attempt.refuseForGood(Reason.TOO_DEMANDING);
            }
            log.warn("{} of {} is tried again: {}", attempt.notes.task(), attempt.draft(), e.getMessage());
            throw Failures.tryAgain("it was killed; the log has it");
        } catch (OurFault e) {
            log.warn("{} of {} failed: {}", attempt.notes.task(), attempt.draft(), e.getMessage());
            throw attempt.ours("something on our side didn't work; the log has it");
        } catch (RuntimeException e) {
            log.error("{} of {} failed", attempt.notes.task(), attempt.draft(), e);
            throw attempt.ours("something unexpected on our side; the log has it");
        } finally {
            attempt.end();
            beat.interrupt();
        }
    }

    /** Right before ffmpeg starts on a piece: noted first, so a worker that dies now has used up this try. */
    void begin() {
        begun = true;
        note(Notes::begin);
    }

    /** The disk was full when this try ended. */
    void noRoom() {
        full = true;
    }

    /** Storage or post-service has answered. */
    void answered() {
        if (notes.away() != null) {
            note(Notes::answered);
        }
    }

    /** Temporal's id of the run this belongs to. */
    String run() {
        return context.getInfo().getWorkflowRunId();
    }

    int tries() {
        return notes.begun();
    }

    int lost() {
        return lost;
    }

    /** Temporal has called the task off, rather than this worker stopping or being out of touch. */
    private boolean calledOff() {
        return stopped instanceof ActivityCanceledException && stopped.getCause() == null;
    }

    private void beat() {
        try {
            while (true) {
                note(n -> n);
                Thread.sleep(1000);
            }
        } catch (InterruptedException e) {
            // the work is done
        }
    }

    private synchronized void note(UnaryOperator<Notes> change) {
        notes = change.apply(notes);
        if (over || stopped != null) {
            return;
        }
        try {
            context.heartbeat(notes);
        } catch (ActivityCompletionException e) {
            stopped = e;
            worker.interrupt();
        }
    }

    private synchronized void end() {
        over = true;
        Thread.interrupted();           // it came too late: the work is done
    }

    private synchronized RuntimeException why() {
        return calledOff() ? stopped : Failures.tryAgain("the worker is stopping");
    }

    private ApplicationFailure ours(String message) {
        boolean alone = !full && IN_A_SLOT.contains(kind()) && notes.faultAt() > 0 && GOT_THROUGH.getOrDefault(kind(), 0L) > notes.faultAt();
        note(n -> n.failed(begun, alone));
        return notes.faults() >= FAULTS ? refuseForGood(Reason.GAVE_UP) : Failures.tryAgain(message);
    }

    /** {@code piece} for each of a video's pieces. */
    private String kind() {
        return notes.task().replaceFirst("-.*", "");
    }

    private ApplicationFailure refuse(Reason reason) {
        note(Notes::refusedAgain);
        if (notes.refused() >= (onlyOnce(reason) ? 1 : TRIES)) {
            return refuseForGood(reason);
        }
        log.info("{} of {} was refused: {}, trying again", notes.task(), draft(), reason.key());
        return Failures.refused(reason, false);
    }

    private ApplicationFailure refuseForGood(Reason reason) {
        log.info("{} of {} was refused: {}", notes.task(), draft(), reason.key());
        return Failures.refused(reason, true);
    }

    /**
     * The check's word about a file is final, and so is that about a photo: there is one slot for everybody's. While cutting, what isn't
     * a matter of time or memory is the same the next time. A file that isn't there is looked for again.
     */
    private boolean onlyOnce(Reason reason) {
        return reason != Reason.GAVE_UP && onlyOnceOfAFile(reason);
    }

    private boolean onlyOnceOfAFile(Reason reason) {
        return notes.task().equals("check") || notes.task().equals("photo")
                || notes.task().equals("cut") && reason != Reason.TOO_DEMANDING;
    }

    private String draft() {
        return context.getInfo().getWorkflowId();
    }
}
