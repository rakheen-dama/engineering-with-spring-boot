package com.engineeringwithspringboot.youtube.processing;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * processing-service's settings. The episodes' options: {@code output} (2, 3), {@code pipeline} (4), {@code handoff}
 * (4b), {@code dedupe} (6).
 *
 * @param output        {@code original} ❌ (publish the upload as it is) | {@code renditions} (one whole MP4 per rung)
 *                      | {@code segments} (HLS media playlists per rung, no ladder manifest) | {@code abr} (and a
 *                      multivariant playlist with each rung's bandwidth)
 * @param pipeline      {@code single-job} ❌ (one activity does everything; a crash starts it over) | {@code dag}
 *                      (split, one activity per segment and rung, in parallel; then package)
 * @param handoff       {@code bytes} ❌ (transcoded segments travel through Temporal) | {@code urls} (they stay in
 *                      object storage; activities pass keys)
 * @param dedupe        {@code random-id} ❌ | {@code video-id} ❌ (the default reuse policy: a duplicate after the run
 *                      finished starts it again) | {@code video-id-once} (a finished run's id can't be reused)
 * @param segment       target segment length (the source is cut at its keyframes, at least this far apart)
 * @param ladder        the renditions, highest first
 */
@ConfigurationProperties("processing")
public record ProcessingProperties(String output, String pipeline, String handoff, String dedupe, Duration segment,
                                   List<Rung> ladder, Temporal temporal, Storage storage, VideoService videoService,
                                   Media media) {

    /** A misspelt option fails at startup, not at the first upload. */
    public ProcessingProperties {
        oneOf("processing.output", output, "original", "renditions", "segments", "abr");
        oneOf("processing.pipeline", pipeline, "single-job", "dag");
        oneOf("processing.handoff", handoff, "bytes", "urls");
        oneOf("processing.dedupe", dedupe, "random-id", "video-id", "video-id-once");
    }

    static void oneOf(String name, String value, String... allowed) {
        if (!List.of(allowed).contains(value)) {
            throw new IllegalArgumentException(name + " is '" + value + "', not one of " + List.of(allowed));
        }
    }

    /** One rung of the ladder: its size and the bitrates it is encoded at (kbit/s). */
    public record Rung(String name, int width, int height, int videoKbps, int audioKbps) {
    }

    /**
     * @param taskQueue       the workflow and its activities' task queue
     * @param transcodeSlots  activities one instance runs at once (each one an ffmpeg process)
     * @param heartbeat       a transcode that hasn't heartbeated for this long is retried elsewhere (worker died)
     * @param workersEnabled  false: this instance only starts workflows
     * @param maxPendingTranscodes transcodes a run keeps scheduled at once, at most: Temporal refuses an activity past
     *                        2,000 pending in one run, and recommends 500 or fewer
     */
    public record Temporal(String target, String namespace, String taskQueue, int transcodeSlots, Duration heartbeat,
                           boolean workersEnabled, int maxPendingTranscodes) {

        public Temporal {
            if (maxPendingTranscodes < 1 || maxPendingTranscodes > 2000) {
                throw new IllegalArgumentException("processing.temporal.max-pending-transcodes is "
                        + maxPendingTranscodes + ": Temporal allows 1 to 2,000 pending activities per run");
            }
        }
    }

    /**
     * @param eventsTargetArn the storage's webhook target to subscribe the bucket to (blank: don't subscribe)
     * @param eventsToken     the bearer token storage sends with each event
     */
    public record Storage(URI endpoint, String region, String bucket, String accessKey, String secretKey,
                          String eventsTargetArn, String eventsToken) {
    }

    /** video-service, for status and published media; every call has these timeouts and presents {@code token}. */
    public record VideoService(URI url, String token, Duration connectTimeout, Duration readTimeout) {
    }

    /** ffmpeg and ffprobe (on the PATH, or absolute paths) and where they work. */
    public record Media(String ffmpeg, String ffprobe, Path scratch) {
    }
}
