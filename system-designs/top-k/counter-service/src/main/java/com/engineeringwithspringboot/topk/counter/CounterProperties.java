package com.engineeringwithspringboot.topk.counter;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Every option is one property (compose.yaml passes each through).
 *
 * @param partitions      partitions of the views topic; partition p is counted on shard p % shards
 * @param flushInterval   batched ingest: how long views are summed in memory before one write per shard
 * @param flushMaxViews   batched ingest: flush earlier once this many views are pending
 * @param dedupeWindow    episode 11: how long a counted request's key is kept, so a resend within it is skipped
 * @param publishInterval how often every window's top K is published
 * @param keep            how many videos a snapshot holds (the most a reader may ask for)
 */
@ConfigurationProperties("counter")
public record CounterProperties(
        Topics topics, int partitions, String group, Database database,
        Ingest ingest, Duration flushInterval, int flushMaxViews,
        Offsets offsets, Time time, Windows windows, RollingHour rollingHour, Mode mode,
        Dedupe dedupe, Duration dedupeWindow,
        Cms cms, Redis redis, Duration publishInterval, int keep) {

    public record Topics(String views, String snapshots) {
    }

    /** The shard databases, in order; all as counter-service's own user. */
    public record Database(List<String> urls, String username, String password, int poolSize) {
    }

    /** Episode 4. */
    public enum Ingest { PER_VIEW, BATCHED }

    /** Episode 5: where the consumed position is stored. */
    public enum Offsets { KAFKA, DATABASE }

    /** Episode 6: which time a view is counted at. */
    public enum Time { ARRIVAL, EVENT }

    /** Episode 8 (and 8b): how the day, month and all-time windows are kept. */
    public enum Windows { HOUR_ROWS, ROLLUPS, CONTINUOUS_AGGREGATES }

    /** Episode 9: the sliding last 60 minutes. */
    public enum RollingHour { TUMBLING, MINUTE_SUM, RUNNING }

    /** Episode 10. */
    public enum Mode { EXACT, CMS }

    /**
     * Episode 11: whether a resent request (same {@code Idempotency-Key}) is told from new views. Exact counts only:
     * episode 10's sketches add every copy.
     */
    public enum Dedupe { NONE, REQUEST_KEY }

    /**
     * Episode 10's sketch: {@code CMS.INITBYPROB key error probability}. Redis sizes it as width = 2 / error,
     * depth = ceil(log2(1 / probability)).
     */
    public record Cms(double error, double probability) {
    }

    public record Redis(URI uri, String username, String password, String prefix, Duration timeout) {
    }
}
