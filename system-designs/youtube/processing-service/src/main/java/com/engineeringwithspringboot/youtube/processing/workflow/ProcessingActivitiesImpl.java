package com.engineeringwithspringboot.youtube.processing.workflow;

import com.engineeringwithspringboot.youtube.processing.ProcessingHooks;
import com.engineeringwithspringboot.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.youtube.processing.ProcessingProperties.Rung;
import com.engineeringwithspringboot.youtube.processing.media.Ffmpeg.ExitedWithError;
import com.engineeringwithspringboot.youtube.processing.media.Playlists;
import com.engineeringwithspringboot.youtube.processing.media.Transcoder;
import com.engineeringwithspringboot.youtube.processing.media.Transcoder.Probe;
import com.engineeringwithspringboot.youtube.processing.storage.Bucket;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.ChunkRef;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.MediaDoc;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.Segment;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.VariantDoc;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.VideoJob;
import io.temporal.activity.Activity;
import io.temporal.failure.ApplicationFailure;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The workflow's steps. Files move between steps through object storage (work/ and media/), by key: an activity may
 * run on any worker, and nothing large goes through Temporal (whose payloads are capped at 2 MB), except with
 * episode 4b's {@code bytes} handoff ❌.
 */
@Component
public class ProcessingActivitiesImpl implements ProcessingActivities {

    private final Bucket bucket;
    private final Transcoder transcoder;
    private final VideoServiceClient videoService;
    private final ProcessingHooks hooks;
    private final Path scratch;

    ProcessingActivitiesImpl(Bucket bucket, Transcoder transcoder, VideoServiceClient videoService,
                             ObjectProvider<ProcessingHooks> hooks, ProcessingProperties properties) {
        this.bucket = bucket;
        this.transcoder = transcoder;
        this.videoService = videoService;
        this.hooks = hooks.getIfAvailable(() -> ProcessingHooks.NONE);
        this.scratch = properties.media().scratch();
        Scratch.removeStale(scratch);
    }

    @Override
    public void markProcessing(String videoId) {
        videoService.status(videoId, "PROCESSING");
    }

    @Override
    public Probe probe(VideoJob job) {
        return heartbeating(() -> {
            try (var dir = new Scratch(scratch, job.videoId())) {
                var source = dir.file("source");
                bucket.download(job.sourceKey(), source);
                return transcoder.probe(source);
            } catch (ExitedWithError e) {
                // Not a video (or one ffprobe can't read): retrying won't change that. An interrupted or slow
                // ffprobe is a plain MediaException, and is retried.
                throw ApplicationFailure.newNonRetryableFailure(e.getMessage(), "UnreadableMedia");
            }
        });
    }

    @Override
    public MediaDoc publishOriginal(VideoJob job, Probe probe) {
        return heartbeating(() -> {
            var ext = probe.container().split(",")[0];
            var path = "original." + ext;
            bucket.copy(job.sourceKey(), mediaKey(job, path), "video/" + ext);
            var codecs = probe.audioCodec() == null ? probe.videoCodec() : probe.videoCodec() + "," + probe.audioCodec();
            return new MediaDoc("original", probe.durationSeconds(), null, List.of(new VariantDoc("original",
                    probe.width(), probe.height(), 0, codecs, ext, path)));
        });
    }

    @Override
    public List<ChunkRef> split(VideoJob job) {
        return heartbeating(() -> {
            try (var dir = new Scratch(scratch, job.videoId())) {
                var source = dir.file("source");
                bucket.download(job.sourceKey(), source);
                var refs = new ArrayList<ChunkRef>();
                for (var chunk : transcoder.split(source, dir.path(), job.segmentSeconds(), this::heartbeat)) {
                    var key = workKey(job, "chunks/%04d.mkv".formatted(chunk.index()));
                    bucket.upload(chunk.file(), key, "video/x-matroska", "no-store");
                    refs.add(new ChunkRef(chunk.index(), key, chunk.startSeconds(), chunk.durationSeconds()));
                }
                return refs;
            }
        });
    }

    @Override
    public Segment transcode(VideoJob job, ChunkRef chunk, Rung rung) {
        return heartbeating(() -> {
            try (var dir = new Scratch(scratch, job.videoId())) {
                var in = dir.file("chunk.mkv");
                bucket.download(chunk.key(), in);
                var out = dir.file("segment.ts");
                transcodeOne(job, chunk.index(), chunk.startSeconds(), in, rung, out);
                var key = segmentKey(job, rung, chunk.index());
                long size = Files.size(out);
                if (job.handoff().equals("bytes")) {
                    return new Segment(chunk.index(), rung.name(), key, size, chunk.durationSeconds(), Files.readAllBytes(out));
                }
                bucket.upload(out, key, "video/mp2t", Bucket.IMMUTABLE);
                return new Segment(chunk.index(), rung.name(), key, size, chunk.durationSeconds(), null);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    @Override
    public MediaDoc packageMedia(VideoJob job, Probe probe, List<Segment> segments) {
        return heartbeating(() -> {
            try (var dir = new Scratch(scratch, job.videoId())) {
                for (var segment : segments) {
                    if (segment.bytes() != null) {
                        bucket.put(segment.bytes(), segment.key(), "video/mp2t", Bucket.IMMUTABLE);
                    }
                }
                var downloaded = new java.util.HashMap<String, Path>();
                return pack(job, probe, segments, dir, segment -> downloaded.computeIfAbsent(segment.key(), key -> {
                    var file = dir.file(segment.rung() + "_" + segment.chunk() + ".ts");
                    bucket.download(key, file);
                    return file;
                }));
            }
        });
    }

    @Override
    public MediaDoc transcodeAll(VideoJob job, Probe probe) {
        return heartbeating(() -> {
            try (var dir = new Scratch(scratch, job.videoId())) {
                var source = dir.file("source");
                bucket.download(job.sourceKey(), source);
                var chunksDir = dir.sub("chunks");
                var segments = new ArrayList<Segment>();
                var files = new java.util.HashMap<String, Path>();
                for (var chunk : transcoder.split(source, chunksDir, job.segmentSeconds(), this::heartbeat)) {
                    for (var rung : job.ladder()) {
                        var out = dir.file(rung.name() + "_" + chunk.index() + ".ts");
                        transcodeOne(job, chunk.index(), chunk.startSeconds(), chunk.file(), rung, out);
                        var key = segmentKey(job, rung, chunk.index());
                        bucket.upload(out, key, "video/mp2t", Bucket.IMMUTABLE);
                        segments.add(new Segment(chunk.index(), rung.name(), key, Files.size(out), chunk.durationSeconds(),
                                null));
                        files.put(key, out);
                    }
                }
                return pack(job, probe, segments, dir, segment -> files.get(segment.key()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    @Override
    public void publish(String videoId, MediaDoc media) {
        videoService.publish(videoId, media);
    }

    @Override
    public void markFailed(String videoId, String reason) {
        videoService.status(videoId, "FAILED");
    }

    @Override
    public void cleanUp(VideoJob job) {
        heartbeating(() -> {
            bucket.deletePrefix("work/" + job.videoId() + "/");
            return null;
        });
    }

    private void transcodeOne(VideoJob job, int chunk, double start, Path in, Rung rung, Path out) {
        try {
            hooks.transcodeStarting(job.videoId(), chunk, rung.name());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("worker stopping", e);
        }
        boolean succeeded = false;
        try {
            transcoder.transcode(in, start, rung, out, this::heartbeat);
            succeeded = true;
        } finally {
            hooks.transcodeEnded(job.videoId(), chunk, rung.name(), succeeded);
        }
    }

    /**
     * Publishes the output the job asks for over its transcoded segments: per rung either a media playlist
     * ({@code segments}, {@code abr}, the latter with a multivariant playlist too) or one MP4 ({@code renditions}).
     */
    private MediaDoc pack(VideoJob job, Probe source, List<Segment> segments, Scratch dir,
                          java.util.function.Function<Segment, Path> local) {
        var variants = new ArrayList<VariantDoc>();
        var master = new ArrayList<Playlists.Variant>();
        String codecs = null;
        double duration = 0;
        for (var rung : job.ladder()) {
            var mine = segments.stream().filter(s -> s.rung().equals(rung.name()))
                    .sorted(Comparator.comparingInt(Segment::chunk)).toList();
            duration = mine.stream().mapToDouble(Segment::durationSeconds).sum();
            long peak = mine.stream().mapToLong(s -> Math.round(s.sizeBytes() * 8 / s.durationSeconds())).max().orElse(0);
            long average = Math.round(mine.stream().mapToLong(Segment::sizeBytes).sum() * 8 / duration);
            if (codecs == null) {
                codecs = Transcoder.codecs(transcoder.probe(local.apply(mine.getFirst())));
            }
            if (job.output().equals("renditions")) {
                var mp4 = dir.file(rung.name() + ".mp4");
                transcoder.concat(mine.stream().map(local).toList(), mp4, this::heartbeat);
                var path = rung.name() + ".mp4";
                bucket.upload(mp4, mediaKey(job, path), "video/mp4", Bucket.IMMUTABLE);
                variants.add(new VariantDoc(rung.name(), rung.width(), rung.height(), peak, codecs, "mp4", path));
            } else {
                var playlist = Playlists.media(mine.stream()
                        .map(s -> new Playlists.Entry("%04d.ts".formatted(s.chunk()), s.durationSeconds())).toList());
                var path = rung.name() + "/index.m3u8";
                bucket.put(playlist.getBytes(), mediaKey(job, path), "application/vnd.apple.mpegurl", Bucket.SHORT);
                variants.add(new VariantDoc(rung.name(), rung.width(), rung.height(), peak, codecs, "hls", path));
                master.add(new Playlists.Variant(path, peak, average, rung.width(), rung.height(), codecs));
            }
        }
        String masterPath = null;
        if (job.output().equals("abr")) {
            masterPath = "master.m3u8";
            bucket.put(Playlists.multivariant(master).getBytes(), mediaKey(job, masterPath),
                    "application/vnd.apple.mpegurl", Bucket.SHORT);
        }
        return new MediaDoc(job.output(), duration, masterPath, variants);
    }

    /** Where a segment goes: straight to media/ when the playlists will point at it, else to work/. */
    private static String segmentKey(VideoJob job, Rung rung, int chunk) {
        var path = rung.name() + "/%04d.ts".formatted(chunk);
        return job.output().equals("renditions") ? workKey(job, "seg/" + path) : mediaKey(job, path);
    }

    private static String mediaKey(VideoJob job, String path) {
        return "media/" + job.videoId() + "/" + path;
    }

    private static String workKey(VideoJob job, String path) {
        return "work/" + job.videoId() + "/" + path;
    }

    private void heartbeat() {
        Activity.getExecutionContext().heartbeat(null);
    }

    /**
     * Runs an activity's work while a side thread heartbeats every second: downloads, uploads and probes take time
     * too, and an activity that stops heartbeating for the heartbeat timeout is retried on another worker. When this
     * worker dies, the heartbeats stop with it.
     */
    private <T> T heartbeating(java.util.function.Supplier<T> work) {
        var context = Activity.getExecutionContext();
        var beat = Thread.ofVirtual().start(() -> {
            try {
                while (true) {
                    Thread.sleep(1000);
                    context.heartbeat(null);
                }
            } catch (InterruptedException | RuntimeException stop) {
                // done, or cancelled: the activity's own thread sees the cancellation too
            }
        });
        try {
            return work.get();
        } finally {
            beat.interrupt();
        }
    }

    /** A scratch directory for one activity, deleted afterwards. */
    static final class Scratch implements AutoCloseable {

        private final Path dir;

        Scratch(Path root, String videoId) {
            try {
                Files.createDirectories(root);
                this.dir = Files.createTempDirectory(root, videoId + "-");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        Path path() {
            return dir;
        }

        Path file(String name) {
            return dir.resolve(name);
        }

        Path sub(String name) {
            try {
                return Files.createDirectories(dir.resolve(name));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void close() {
            delete(dir);
        }

        /**
         * Deletes scratch directories older than an activity can run (30 min): left by a worker that was killed
         * before it could clean up. Younger ones may belong to another instance sharing the directory.
         */
        static void removeStale(Path root) {
            var cutoff = java.time.Instant.now().minus(java.time.Duration.ofHours(1));
            try (Stream<Path> dirs = Files.list(root)) {
                dirs.filter(d -> {
                    try {
                        return Files.getLastModifiedTime(d).toInstant().isBefore(cutoff);
                    } catch (IOException e) {
                        return false;
                    }
                }).forEach(Scratch::delete);
            } catch (IOException ignored) {
                // no scratch directory yet
            }
        }

        private static void delete(Path dir) {
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (IOException ignored) {
                // best effort: a scratch directory
            }
        }
    }
}
