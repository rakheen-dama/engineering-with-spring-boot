package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.media.Cut;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Format;
import com.engineeringwithspringboot.showcase.instagram.processing.media.PictureFiles;
import com.engineeringwithspringboot.showcase.instagram.processing.media.PictureFiles.Picture;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Quality;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Ratio;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Source;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Interrupted;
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
 * Every step without ffmpeg, storage or post-service, for a photo, or a video of 60 s in three qualities. What goes wrong is up to
 * the test: {@link #before} is called when a task starts, {@link #during} once a piece is being transcoded.
 */
class FakeTasks implements StepTasks, PhotoTasks, VideoTasks {

    interface Script {

        void run(String task, int time) throws InterruptedException;
    }

    volatile Script before = (task, time) -> { };
    volatile Script during = (task, time) -> { };
    volatile int pieces = 15;
    /** Of the disk. */
    volatile boolean full;
    volatile Start answer;
    volatile Told told = new Told("the-post", null, false);
    volatile Told toldRefused = new Told(null, null, true);
    /** "+ check", "- check": began, ended. */
    final List<String> log = new CopyOnWriteArrayList<>();
    final Map<String, AtomicInteger> times = new ConcurrentHashMap<>();
    final AtomicInteger transcoded = new AtomicInteger();
    final List<Media> ready = new CopyOnWriteArrayList<>();
    final List<Reason> refused = new CopyOnWriteArrayList<>();

    FakeTasks(String kind) {
        this.answer = yes(kind, 1);
    }

    static Start yes(String kind, int runs) {
        return new Start(true, "ben", kind, 5_000_000_000L, Instant.parse("2027-01-02T10:00:00Z"), runs, null);
    }

    static Start no(String reason) {
        return new Start(false, null, null, 0, null, 0, reason);
    }

    private <T> T task(String name, T result) {
        return Attempt.of(name, attempt -> {
            begin(name, attempt);
            try {
                return result;
            } finally {
                log.add("- " + name);
            }
        });
    }

    private void begin(String name, Attempt attempt) {
        if (full) {
            attempt.noRoom();
        }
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
    public Start ask(String draftId) {
        return task("ask", answer);
    }

    @Override
    public PictureFiles photo(String draftId) {
        return task("photo", new PictureFiles(List.of(new Picture(320, 240, "320.webp", "320.jpg"), new Picture(1080, 810, "1080.webp", "1080.jpg")),
                "data:image/webp;base64,AAAA"));
    }

    @Override
    public Source check(String draftId) {
        return task("check", new Source(Format.MP4, 1920, 1080, 0, 1, Ratio.of(1, 25), Ratio.of(25), 60.0, 0,
                List.of(new Quality("720p", 1280, 720, 2500), new Quality("480p", 854, 480, 1050), new Quality("240p", 426, 240, 350))));
    }

    @Override
    public Cut cut(String draftId, Source source) {
        var chunks = new ArrayList<Cut.Chunk>();
        for (int i = 0; i < pieces; i++) {
            chunks.add(new Cut.Chunk(i, Ratio.of(10 + 4 * i), i, i));
        }
        return task("cut", new Cut(Ratio.of(25), Ratio.of(10), 100 * pieces, 100L * pieces - 1, chunks));
    }

    @Override
    public PieceDone transcode(PieceOrder order) {
        var name = PrepareMediaRun.pieceTask(order.quality().name(), order.piece().index());
        return Attempt.of(name, attempt -> {
            begin(name, attempt);
            try {
                attempt.begin();
                transcoded.incrementAndGet();
                run(during, name, attempt.tries());
                return new PieceDone(attempt.tries(), attempt.lost(), 1000);
            } finally {
                log.add("- " + name);
            }
        });
    }

    @Override
    public Bits sound(String draftId, Cut cut) {
        return task("sound", new Bits(128_000, 128_000));
    }

    @Override
    public PictureFiles stills(String draftId, Source source, Cut cut) {
        return task("stills", new PictureFiles(List.of(new Picture(320, 180, "320.webp", "320.jpg"), new Picture(1080, 608, "1080.webp", "1080.jpg")),
                "data:image/webp;base64,AAAA"));
    }

    @Override
    public List<Long> playlists(String draftId, Cut cut, List<Rendition> renditions, Bits sound) {
        return task("playlists", List.of(3L, 2L, 1L));
    }

    @Override
    public Told ready(String draftId, Media media) {
        var answer = task("ready", told);
        ready.add(media);
        return answer;
    }

    @Override
    public Told refused(String draftId, boolean photo, Reason reason) {
        var answer = task("refused", toldRefused);
        refused.add(reason);
        return answer;
    }

    @Override
    public void removeWork(String draftId) {
        task("removeWork", null);
    }

    @Override
    public void removeMade(String draftId) {
        task("removeMade", null);
    }

    @Override
    public void removeUpload(String draftId) {
        task("removeUpload", null);
    }
}
