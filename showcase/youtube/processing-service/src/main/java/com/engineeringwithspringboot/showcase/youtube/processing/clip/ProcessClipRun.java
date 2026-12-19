package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.engineeringwithspringboot.showcase.youtube.processing.clip.ClipTasks.Published;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ClipTasks.PublishedQuality;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ClipTasks.Rendition;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.MediaTasks.PieceDone;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.MediaTasks.PieceOrder;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.MediaTasks.SoundDone;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.State;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.StepName;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Cut;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Quality;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Reason;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Source;
import com.engineeringwithspringboot.showcase.youtube.processing.storage.Transfers;
import io.temporal.activity.ActivityCancellationType;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Ask, check, cut, transcode, publish, tidy up. Temporal writes down every finished task, so when a worker dies only what was
 * running is done again. While storage or video-service is away a task is tried again for a day; a file that ffmpeg refuses is
 * refused for good. Whatever becomes of the tidying up, a published clip is published.
 * <p>
 * Runs that began with older code are carried on with this one: a change to the order of the tasks needs
 * {@code Workflow.getVersion}.
 */
public class ProcessClipRun implements ProcessClip {

    /** Tasks of one clip that wait or run at once. All clips share the slots: more would hold up the clip behind it. */
    private static final int AT_ONCE = 12;

    /** A clip whose runs have failed so often gets no more: they would go on for ever, with all their transcoding. */
    private static final int MOST_RUNS = 5;

    /** Besides fetching a chunk: two files may take 2 min each, and ffmpeg has 20 s and ten times the length of a piece (5 s at most). */
    private static final Duration PIECE_TIME = Duration.ofMinutes(8);
    private static final Duration SOUND_TIME = Duration.ofHours(2);

    private final Journal journal = new Journal();
    private Order order;
    private String owner;
    private Duration transfer;                     // for the uploaded file, or what is cut from it
    private final Set<String> ended = new TreeSet<>();

    @Override
    public Outcome process(Order order) {
        this.order = order;
        var id = order.clipId();
        var start = clip(Duration.ofSeconds(10)).ask(id);
        if (!start.start()) {
            return Outcome.nothingToDo(start.reason());
        }
        owner = start.owner();
        journal.uploaded(order.completedAt() != null ? order.completedAt() : start.uploadedAt());

        transfer = Transfers.time(start.sizeBytes());
        if (start.runs() > MOST_RUNS) {
            journal.begin(StepName.CHECKED);
            return refuse(id, Reason.GAVE_UP);
        }

        Published clip;
        try {
            clip = make(id);
        } catch (ActivityFailure e) {
            var reason = Failures.reason(e);
            if (reason.isEmpty()) {                          // a bug: nobody is told "refused"
                journal.failed();
                clip(Duration.ofMinutes(5)).removeAll(id);
                throw e;
            }
            return refuse(id, reason.get());
        }
        try {
            clip(Duration.ofSeconds(10)).reportPublished(id, clip);
        } catch (ActivityFailure e) {
            if (Failures.unwanted(e)) {                  // any other failure may hide that it is published
                clip(Duration.ofMinutes(5)).removeAll(id);
            }
            throw e;
        }
        try {
            clip(Duration.ofMinutes(5)).removeWork(id);
        } catch (ActivityFailure e) {
            Workflow.getLogger(ProcessClipRun.class).warn("the work files of clip {} are still there", id);
        }
        return Outcome.published();
    }

    private Published make(String id) {
        journal.begin(StepName.CHECKED);
        var source = media("check", Duration.ofMinutes(3).plus(transfer)).check(id);
        journal.done();

        journal.begin(StepName.CUT);
        var cut = media("cut", Duration.ofHours(3).plus(transfer)).cut(id, source);
        journal.planned(source.qualities().stream().map(Quality::name).toList(), cut.count());
        journal.done();

        journal.begin(StepName.TRANSCODED);
        var made = transcode(id, source, cut);
        journal.done();

        journal.begin(StepName.PUBLISHED);
        var sound = made.sound == null ? null : made.sound.get();
        var listed = clip(Duration.ofMinutes(10)).playlists(id, cut, made.renditions(source), sound == null ? null : sound.bits());
        journal.done();
        var qualities = new ArrayList<PublishedQuality>();
        for (int i = 0; i < source.qualities().size(); i++) {
            var quality = source.qualities().get(i);
            qualities.add(new PublishedQuality(quality.name(), quality.width(), quality.height(), listed.bandwidth().get(i)));
        }
        return new Published("master.m3u8", "still.jpg", Math.round(cut.length().toDouble() * 1000) / 1000.0, sound != null,
                listed.bytes() + made.bytes(), qualities, processing(State.FINISHED));
    }

    /** What the transcoding step leaves behind: by quality, then by piece. */
    private static final class Made {

        private Promise<SoundDone> sound;
        private Promise<Long> still;
        private final List<List<PieceDone>> pieces = new ArrayList<>();

        List<Rendition> renditions(Source source) {
            var all = new ArrayList<Rendition>();
            for (int q = 0; q < pieces.size(); q++) {
                all.add(new Rendition(source.qualities().get(q), pieces.get(q).stream().map(PieceDone::pieceBytes).toList()));
            }
            return all;
        }

        long bytes() {
            return still.get() + (sound == null ? 0 : sound.get().bytes())
                    + pieces.stream().flatMap(List::stream).mapToLong(PieceDone::bytes).sum();
        }
    }

    /**
     * Every piece in every quality, the sound and the still, each a task of its own. When one fails for good, the rest is
     * called off, and this waits until it has really stopped: a task that is still running could write a file after they were
     * all removed.
     */
    private Made transcode(String id, Source source, Cut cut) {
        var made = new Made();
        var pending = new ArrayList<Promise<?>>();
        var scope = Workflow.newCancellationScope(() -> {
            made.still = ending("still", Async.function(media("still", PIECE_TIME.plus(transfer))::still,
                    order(id, source, cut, cut.count() / 3, source.qualities().getFirst())));
            pending.add(made.still);
            if (source.sound() != null) {
                made.sound = ending("sound", Async.function(media("sound", SOUND_TIME.plus(transfer))::sound, id, cut));
                pending.add(made.sound);
            }
            for (var ignored : source.qualities()) {
                made.pieces.add(new ArrayList<>());
            }
            for (int p = 0; p < cut.count(); p++) {
                for (int q = 0; q < source.qualities().size(); q++) {
                    if (pending.size() >= AT_ONCE) {
                        next(pending);
                    }
                    pending.add(piece(id, source, cut, p, q));
                }
            }
            while (!pending.isEmpty()) {
                next(pending);
            }
        });
        try {
            scope.run();
        } catch (ActivityFailure e) {
            callOff(scope, pending);
            throw e;
        }
        for (int q = 0; q < source.qualities().size(); q++) {
            for (int p = 0; p < cut.count(); p++) {
                made.pieces.get(q).add(journal.piece(q, p));
            }
        }
        return made;
    }

    private <T> Promise<T> ending(String task, Promise<T> made) {
        return made.thenApply(result -> {
            ended.add(task);
            return result;
        });
    }

    private Promise<PieceDone> piece(String id, Source source, Cut cut, int p, int q) {
        var quality = source.qualities().get(q);
        return Async.function(media(pieceTask(quality.name(), p), PIECE_TIME.plus(transfer))::transcode, order(id, source, cut, p, quality))
                .handle((done, failure) -> {
                    var result = failure instanceof ActivityFailure e ? Failures.soFar(e).orElse(null) : done;
                    if (result != null) {
                        journal.piece(q, p, result);
                    }
                    if (failure != null) {
                        throw failure;
                    }
                    return done;
                });
    }

    /** Waits until one of them has ended, and fails if it did. */
    private static void next(List<Promise<?>> pending) {
        Promise.anyOf(pending.toArray(Promise<?>[]::new)).get();
        pending.removeIf(p -> p.isCompleted() && p.getFailure() == null);
    }

    private void callOff(CancellationScope scope, List<Promise<?>> pending) {
        if (Workflow.getVersion("tries-of-refused-clips", Workflow.DEFAULT_VERSION, 1) > Workflow.DEFAULT_VERSION) {
            try {                                    // one that waits for its next try is gone without a word when it is called off
                journal.started(clip(Duration.ofSeconds(10)).tries());
            } catch (ActivityFailure e) {
                Workflow.getLogger(ProcessClipRun.class).warn("the map of a refused clip will miss some tries");
            }
        }
        scope.cancel("the clip can't be made");
        for (var task : pending) {
            try {
                task.get();
            } catch (RuntimeException ended) {
                // refused, or called off before it was finished: either way it has stopped
            }
        }
    }

    /** Takes back what was published before it says so. */
    private Outcome refuse(String id, Reason reason) {
        journal.failed();
        clip(Duration.ofMinutes(5)).removeAll(id);
        clip(Duration.ofSeconds(10)).reportRefused(id, reason, processing(State.FINISHED));
        return Outcome.refused(reason);
    }

    private static PieceOrder order(String id, Source source, Cut cut, int piece, Quality quality) {
        return new PieceOrder(id, cut.piece(piece), quality, cut.rate(), cut.zero(), source.rotation());
    }

    /** A piece's task: its name in Temporal's UI, and how {@code steps} finds it among the running ones. */
    public static String pieceTask(String quality, int piece) {
        return "piece-" + quality + "-" + piece;
    }

    private ClipTasks clip(Duration oneTry) {
        return Workflow.newActivityStub(ClipTasks.class, options(oneTry).setTaskQueue(Queues.CLIPS).build());
    }

    private MediaTasks media(String name, Duration oneTry) {
        return Workflow.newActivityStub(MediaTasks.class,
                options(oneTry).setTaskQueue(Queues.MEDIA).setSummary(name).build());
    }

    private ActivityOptions.Builder options(Duration oneTry) {
        var first = Duration.ofSeconds(1);
        return ActivityOptions.newBuilder()
                .setStartToCloseTimeout(oneTry)
                .setScheduleToCloseTimeout(order.giveUpAfter())
                .setHeartbeatTimeout(Duration.ofSeconds(10))                 // a worker that died is noticed after this
                .setCancellationType(ActivityCancellationType.WAIT_CANCELLATION_COMPLETED)
                .setRetryOptions(RetryOptions.newBuilder()                   // no limit on the tries: the day is the limit
                        .setInitialInterval(order.pauseMax().compareTo(first) < 0 ? order.pauseMax() : first)
                        .setBackoffCoefficient(2)
                        .setMaximumInterval(order.pauseMax())
                        .build());
    }

    @Override
    public View view() {
        return new View(order, owner, processing(State.RUNNING), ended, journal.lost());
    }

    private Processing processing(State state) {
        return journal.processing(Workflow.getInfo().getWorkflowId(), state);
    }
}
