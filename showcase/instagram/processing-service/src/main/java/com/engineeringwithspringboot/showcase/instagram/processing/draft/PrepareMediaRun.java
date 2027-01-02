package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.draft.Media.Video;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.Media.VideoQuality;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.StepTasks.Rendition;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.VideoTasks.PieceDone;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.VideoTasks.PieceOrder;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Cut;
import com.engineeringwithspringboot.showcase.instagram.processing.media.PictureFiles;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Source;
import com.engineeringwithspringboot.showcase.instagram.processing.storage.Transfers;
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
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Ask, make, report, tidy up. Temporal writes down every finished task, so when a worker dies only what was running is done again.
 * While storage or post-service is away a task is tried again for a day; a file that ffmpeg refuses is refused for good. Whatever
 * becomes of the tidying up, a post is a post.
 * <p>
 * Runs that began with older code are carried on with this one: a change to the order of the tasks needs
 * {@code Workflow.getVersion}.
 */
public class PrepareMediaRun implements PrepareMedia {

    /** Tasks of one video that wait or run at once. All videos share the slots: more would hold up the next one's check. */
    private static final int AT_ONCE = 4;

    /** A draft whose runs have failed so often gets no more: they would go on for ever, with all their work. */
    private static final int MOST_RUNS = 5;

    private static final String PHOTO = "photo";
    private static final String ALREADY_POSTED = "already-posted";

    private static final Duration PHOTO_TIME = Duration.ofSeconds(60);
    /** Besides fetching a chunk: two files may take 2 min each, and ffmpeg has 20 s and ten times the length of a piece (5 s at most). */
    private static final Duration PIECE_TIME = Duration.ofMinutes(8);
    private static final Duration SOUND_TIME = Duration.ofHours(2);

    private static final Duration TALK = Duration.ofSeconds(10);
    private static final Duration TIDY = Duration.ofMinutes(5);

    private final Set<String> ended = new TreeSet<>();
    private Order order;
    private String ownerId;
    private Stage stage = Stage.CHECKING;
    private PieceDone[][] pieces = {};                 // by quality, then by piece; null: not done

    @Override
    public Outcome prepare(Order order) {
        this.order = order;
        var id = order.draftId();
        var start = steps(TALK).ask(id);
        if (!start.start()) {
            stage = Stage.FINISHED;
            if (!ALREADY_POSTED.equals(start.reason())) {
                removeUpload(id);
            }
            return Outcome.nothingToDo(start.reason());
        }
        ownerId = start.ownerId();
        boolean photo = PHOTO.equals(start.kind());
        if (start.runs() > MOST_RUNS) {
            return refuse(id, photo, Reason.GAVE_UP);
        }
        Media media;
        try {
            media = photo ? photo(id) : video(id, Transfers.time(start.sizeBytes()));
        } catch (ActivityFailure e) {
            return refuse(id, photo, Failures.reason(e));
        }
        stage = Stage.PUBLISHING;
        var told = steps(TALK).ready(id, media);       // if this fails for good nothing is removed: it may be a post all the same
        if (told.postId() == null) {
            steps(TIDY).removeMade(id);
            return closed(id, told);
        }
        stage = Stage.FINISHED;
        removeWork(id);
        return Outcome.posted(told.postId());
    }

    private Media photo(String id) {
        stage = Stage.MAKING;
        var made = Workflow.newActivityStub(PhotoTasks.class, options(PHOTO_TIME).setTaskQueue(Queues.PHOTOS).build()).photo(id);
        ended.add(PHOTO);
        return new Media(made.largest().width(), made.largest().height(), made.preview(), made.pictures(), null);
    }

    private Media video(String id, Duration transfer) {
        var source = onVideo("check", Duration.ofMinutes(3).plus(transfer)).check(id);
        ended.add("check");

        stage = Stage.CUTTING;
        var cut = onVideo("cut", Duration.ofHours(3).plus(transfer)).cut(id, source);
        ended.add("cut");
        pieces = new PieceDone[source.qualities().size()][cut.count()];

        stage = Stage.MAKING;
        var made = make(id, source, cut, transfer);

        stage = Stage.PUBLISHING;
        var renditions = new ArrayList<Rendition>();
        for (int q = 0; q < pieces.length; q++) {
            renditions.add(new Rendition(source.qualities().get(q), Arrays.stream(pieces[q]).map(PieceDone::bytes).toList()));
        }
        boolean sound = made.sound != null;
        var bandwidths = steps(Duration.ofMinutes(10)).playlists(id, cut, renditions, sound ? made.sound.get() : null);
        ended.add("playlists");
        var qualities = new ArrayList<VideoQuality>();
        for (int i = 0; i < bandwidths.size(); i++) {
            var quality = source.qualities().get(i);
            qualities.add(new VideoQuality(quality.name(), quality.width(), quality.height(), bandwidths.get(i)));
        }
        var largest = qualities.getFirst();
        var stills = made.stills.get();
        return new Media(largest.width(), largest.height(), stills.preview(), stills.pictures(), new Video("master.m3u8",
                Math.round(cut.length().toDouble() * 1000) / 1000.0, sound, qualities));
    }

    private static final class Made {

        private Promise<PictureFiles> stills;
        private Promise<Bits> sound;
    }

    /**
     * Every piece in every quality, the sound and the stills, each a task of its own. When one fails for good, the rest is
     * called off, and this waits until it has really stopped: a task that is still running could write a file after they were
     * all removed.
     */
    private Made make(String id, Source source, Cut cut, Duration transfer) {
        var made = new Made();
        var pending = new ArrayList<Promise<?>>();
        var scope = Workflow.newCancellationScope(() -> {
            made.stills = ending("stills", Async.function(onVideo("stills", PIECE_TIME.plus(transfer))::stills,
                    id, source, cut));
            pending.add(made.stills);
            if (source.sound() != null) {
                made.sound = ending("sound", Async.function(onVideo("sound", SOUND_TIME.plus(transfer))::sound, id, cut));
                pending.add(made.sound);
            }
            for (int p = 0; p < cut.count(); p++) {
                for (int q = 0; q < source.qualities().size(); q++) {
                    if (pending.size() >= AT_ONCE) {
                        next(pending);
                    }
                    pending.add(piece(id, source, cut, p, q, transfer));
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
        return made;
    }

    private <T> Promise<T> ending(String task, Promise<T> made) {
        return made.thenApply(result -> {
            ended.add(task);
            return result;
        });
    }

    private Promise<PieceDone> piece(String id, Source source, Cut cut, int p, int q, Duration transfer) {
        var quality = source.qualities().get(q);
        var task = pieceTask(quality.name(), p);
        var order = new PieceOrder(id, cut.piece(p), quality, cut.rate(), cut.zero(), source.rotation());
        return ending(task, Async.function(onVideo(task, PIECE_TIME.plus(transfer))::transcode, order).thenApply(done -> {
            pieces[q][p] = done;
            return done;
        }));
    }

    /** Waits until one of them has ended, and fails if it did. */
    private static void next(List<Promise<?>> pending) {
        Promise.anyOf(pending.toArray(Promise<?>[]::new)).get();
        pending.removeIf(p -> p.isCompleted() && p.getFailure() == null);
    }

    private static void callOff(CancellationScope scope, List<Promise<?>> pending) {
        scope.cancel("the video can't be made");
        for (var task : pending) {
            try {
                task.get();
            } catch (RuntimeException stopped) {
                // refused, or called off before it was finished: either way it has stopped
            }
        }
    }

    /** Says so first: post-service may know that the draft is posted, and then what was made is the post's. */
    private Outcome refuse(String id, boolean photo, Reason reason) {
        stage = Stage.PUBLISHING;
        var told = steps(TALK).refused(id, photo, reason);
        stage = Stage.FINISHED;
        if (told.unwanted()) {
            tidy("files made from", id, steps(TIDY)::removeMade);
            removeUpload(id);
        } else {
            removeWork(id);
        }
        return told.no() == null ? Outcome.refused(reason) : Outcome.nothingToDo(told.no());
    }

    /** Somebody else has settled it. */
    private Outcome closed(String id, StepTasks.Told told) {
        stage = Stage.FINISHED;
        if (told.unwanted()) {
            removeUpload(id);
        }
        return Outcome.nothingToDo(told.no());
    }

    private void removeWork(String id) {
        tidy("work files of", id, steps(TIDY)::removeWork);
    }

    private void removeUpload(String id) {
        tidy("uploaded file of", id, steps(TIDY)::removeUpload);
    }

    /** Tried for a day. What becomes of it changes nothing. */
    private static void tidy(String what, String id, Consumer<String> remove) {
        try {
            remove.accept(id);
        } catch (ActivityFailure e) {
            Workflow.getLogger(PrepareMediaRun.class).warn("the {} draft {} couldn't be removed", what, id);
        }
    }

    /** A piece's task: its name in Temporal's UI, and how {@code steps} finds it among the running ones. */
    public static String pieceTask(String quality, int piece) {
        return "piece-" + quality + "-" + piece;
    }

    private StepTasks steps(Duration oneTry) {
        return Workflow.newActivityStub(StepTasks.class, options(oneTry).setTaskQueue(Queues.STEPS).build());
    }

    private VideoTasks onVideo(String name, Duration oneTry) {
        return Workflow.newActivityStub(VideoTasks.class, options(oneTry).setTaskQueue(Queues.VIDEOS).setSummary(name).build());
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
        var done = Arrays.stream(pieces).flatMap(Arrays::stream).filter(p -> p != null).toList();
        return new View(order, ownerId, stage, Arrays.stream(pieces).mapToInt(row -> row.length).sum(), done.size(),
                done.stream().mapToInt(PieceDone::tries).sum(), done.stream().mapToInt(PieceDone::lost).sum(), ended);
    }
}
