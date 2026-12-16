package com.engineeringwithspringboot.youtube.video;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * video-service's settings. The episodes' options: {@code upload.mode} (5), {@code cache.mode} (7),
 * {@code playback.mode} (8), {@code progress.store} and {@code progress.order} (9).
 */
@ConfigurationProperties("video")
public record VideoProperties(Upload upload, Cache cache, Playback playback, Storage storage, Progress progress) {

    /** A misspelt option fails at startup, not at the first request. */
    public VideoProperties {
        oneOf("video.upload.mode", upload.mode(), "single-put", "multipart");
        oneOf("video.cache.mode", cache.mode(), "none", "ttl", "evict-on-update");
        oneOf("video.playback.mode", playback.mode(), "origin", "cdn");
        oneOf("video.progress.store", progress.store(), "per-report", "write-behind");
        oneOf("video.progress.order", progress.order(), "last-arrival", "session-sequence");
        if (upload.partSize().toBytes() < 5L * 1024 * 1024) {
            throw new IllegalArgumentException("video.upload.part-size is " + upload.partSize()
                    + ": S3 refuses parts under 5 MiB (all but the last), when the upload is completed");
        }
    }

    static void oneOf(String name, String value, String... allowed) {
        if (!java.util.List.of(allowed).contains(value)) {
            throw new IllegalArgumentException(name + " is '" + value + "', not one of " + java.util.List.of(allowed));
        }
    }

    /**
     * @param mode         {@code single-put} ❌ (one presigned PUT: an interrupted upload starts over) or
     *                     {@code multipart} (presigned parts; the server records each and a client can resume)
     * @param partSize     the smallest part size; S3 allows 5 MiB to 5 GiB (any size for the last part)
     * @param urlTtl       how long a presigned upload URL stays valid
     * @param abandonAfter an upload still unfinished after this is aborted (its parts are stored, and billed, until then)
     * @param sweepEvery   how often the abandoned-upload sweep runs
     */
    public record Upload(String mode, DataSize partSize, Duration urlTtl, Duration abandonAfter, Duration sweepEvery) {
    }

    /**
     * @param mode {@code none} ❌ (every view reads Postgres), {@code ttl} ❌ (cached until it expires: a video stays
     *             "processing" after it is ready) or {@code evict-on-update} (cached; every change deletes the entry)
     * @param ttl  how long an entry lives (a safety net for {@code evict-on-update})
     */
    public record Cache(String mode, Duration ttl) {
    }

    /**
     * @param mode        {@code origin} ❌ (viewers stream straight from object storage) or {@code cdn} (through the
     *                    edge, with a token in the path)
     * @param edgeBaseUrl the edge as a viewer reaches it
     * @param edgeSecret  shared with the edge (its secure_link check)
     * @param tokenTtl    how long a viewer's token is valid
     */
    public record Playback(String mode, URI edgeBaseUrl, String edgeSecret, Duration tokenTtl) {
    }

    /**
     * Episode 9: where a viewer's playback position goes, reported every few seconds while they watch.
     *
     * @param store      {@code per-report} ❌ (every report is a Postgres write) or {@code write-behind} (reports
     *                   update Redis; the latest position per viewer and video reaches Postgres every flush)
     * @param order      {@code last-arrival} ❌ (the report that arrives last wins) or {@code session-sequence} (a
     *                   report is ordered by its viewing's session, issued by the server, and its sequence in it)
     * @param flushEvery how often write-behind copies changed positions to Postgres (what a Redis loss can cost)
     * @param keyTtl     how long Redis keeps a position after it reached Postgres, unless reported again (an unflushed
     *                   position has no TTL)
     */
    public record Progress(String store, String order, Duration flushEvery, Duration keyTtl) {

        public boolean ordered() {
            return order.equals("session-sequence");
        }
    }

    /**
     * @param endpoint       the S3 API as this service reaches it
     * @param publicEndpoint the S3 API as a client reaches it (presigned URLs name this host; the signature covers it)
     */
    public record Storage(URI endpoint, URI publicEndpoint, String region, String bucket, String accessKey,
                          String secretKey) {
    }
}
