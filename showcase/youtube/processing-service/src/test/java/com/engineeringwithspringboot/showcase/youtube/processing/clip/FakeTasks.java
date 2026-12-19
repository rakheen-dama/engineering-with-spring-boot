package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.engineeringwithspringboot.showcase.youtube.processing.media.Cut;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Quality;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Ratio;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Reason;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Source;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Interrupted;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Every step without ffmpeg, storage or video-service, for a clip of 60 s in three qualities. What goes wrong is up to the
 * test: {@link #before} is called when a task starts, {@link #during} once a piece is being transcoded.
 */
class FakeTasks implements ClipTasks, MediaTasks {

    interface Script {

        void run(String task, int time) throws InterruptedException;
    }

    volatile Script before = (task, time) -> { };
    volatile Script during = (task, time) -> { };
    volatile int pieces = 15;
    volatile Start answer = new Start(true, "tomas", Instant.parse("2026-12-18T10:00:00Z"), null, 5_000_000_000L, 1);
    /** "+ check", "- check": began, ended. */
    final List<String> log = new CopyOnWriteArrayList<>();
    final Map<String, AtomicInteger> times = new ConcurrentHashMap<>();
    final AtomicInteger transcoded = new AtomicInteger();
    final List<Published> published = new CopyOnWriteArrayList<>();
    final List<Reason> refused = new CopyOnWriteArrayList<>();
    volatile Processing reported;

    private <T> T task(String name, T result) {
        return Attempt.of(name, attempt -> {
            begin(name);
            try {
                return result;
            } finally {
                log.add("- " + name);
            }
        });
    }

    private void begin(String name) {
        log.add("+ " + name);
        run(before, name, times.computeIfAbsent(name, n -> new AtomicInteger()).incrementAndGet());
    }

    private static void run(Script script, String name, int time) {
        try {
            script.run(name, time);
        } catch (InterruptedException e) {
            throw new Interrupted();
        }
    }

    static void await(CountDownLatch latch) throws InterruptedException {
        if (!latch.await(60, TimeUnit.SECONDS)) {
            throw new IllegalStateException("nobody opened the latch");
        }
    }

    @Override
    public Start ask(String clipId) {
        return task("ask", answer);
    }

    @Override
    public Source check(String clipId) {
        return task("check", new Source(0, 1, Ratio.of(1, 25), Ratio.of(25), 60.0, 0, List.of(new Quality("720p", 1280, 720, 2500),
                new Quality("480p", 854, 480, 1050), new Quality("240p", 426, 240, 350))));
    }

    @Override
    public Cut cut(String clipId, Source source) {
        var chunks = new ArrayList<Cut.Chunk>();
        for (int i = 0; i < pieces; i++) {
            chunks.add(new Cut.Chunk(i, Ratio.of(10 + 4 * i), i, i));
        }
        return task("cut", new Cut(Ratio.of(25), Ratio.of(10), 100 * pieces, 100L * pieces - 1, chunks));
    }

    @Override
    public PieceDone transcode(PieceOrder order) {
        var name = ProcessClipRun.pieceTask(order.quality().name(), order.piece().index());
        return Attempt.of(name, attempt -> {
            begin(name);
            try {
                attempt.begin();
                transcoded.incrementAndGet();
                run(during, name, attempt.tries());
                return new PieceDone(true, attempt.tries(), attempt.lost(), 1000, 1000);
            } catch (Interrupted e) {
                if (attempt.calledOff()) {
                    return new PieceDone(false, attempt.tries(), attempt.lost(), 0, 0);
                }
                throw e;
            } finally {
                log.add("- " + name);
            }
        });
    }

    @Override
    public SoundDone sound(String clipId, Cut cut) {
        return task("sound", new SoundDone(new Bits(128_000, 128_000), 5000));
    }

    @Override
    public long still(PieceOrder order) {
        return task("still", 300L);
    }

    @Override
    public Listed playlists(String clipId, Cut cut, List<Rendition> renditions, Bits sound) {
        return task("playlists", new Listed(List.of(3L, 2L, 1L), 700));
    }

    @Override
    public Map<String, Integer> tries() {
        return Attempt.of("tries", attempt -> ClipWork.startedOfThisRun());
    }

    @Override
    public void reportPublished(String clipId, Published clip) {
        task("reportPublished", null);
        published.add(clip);
        reported = clip.processing();
    }

    @Override
    public void reportRefused(String clipId, Reason reason, Processing processing) {
        task("reportRefused", null);
        refused.add(reason);
        reported = processing;
    }

    @Override
    public void removeWork(String clipId) {
        task("removeWork", null);
    }

    @Override
    public void removeAll(String clipId) {
        task("removeAll", null);
    }
}
