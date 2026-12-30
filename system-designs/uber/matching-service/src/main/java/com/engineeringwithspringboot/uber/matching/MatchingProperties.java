package com.engineeringwithspringboot.uber.matching;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Every option is one property (compose.yaml passes each through). */
@ConfigurationProperties("matching")
public record MatchingProperties(
        EngineOption engine, Intake intake, Lock offerLock, OnEmpty onEmpty, Assignment assignment,
        Duration offerWindow, Duration batchWindow, Duration retryEvery, int radiusMetres, int maxRadiusMetres,
        int candidates, String group, Topics topics, Temporal temporal, Redis redis,
        URI locationUrl, URI rideUrl, URI pushUrl) {

    /** Episode 7: who remembers that a driver has been asked, and when the time is up. */
    public enum EngineOption { THREAD, DELAY_QUEUE_NAIVE, DELAY_QUEUE, WORKFLOW }

    /** Episode 6: when a ride request is done with, as far as Kafka is concerned. */
    public enum Intake { COMMIT_AFTER_MATCH, COMMIT_AFTER_START }

    /** Episode 5: what keeps a driver from getting two offers at once. */
    public enum Lock { MEMORY, STATUS, REDIS_TTL, LEASE }

    /** Episode 9: what an empty search means. */
    public enum OnEmpty { GIVE_UP, KEEP_LOOKING }

    /**
     * Episode 11: each rider on their own, or all of a region's riders of the last seconds together. A batch is a
     * workflow: with episode 7's other engines everybody is matched on their own.
     */
    public enum Assignment { GREEDY, BATCHED }

    public record Topics(String requests, String updates, int partitions) {
    }

    public record Temporal(String target, String namespace, String taskQueue) {
    }

    public record Redis(String uri, String username, String password, String prefix, Duration timeout) {
    }

    /** The rules of a search, as plain data: a running workflow keeps the ones it was started with. */
    public Rules rules() {
        return new Rules(offerWindow.toMillis(), batchWindow.toMillis(), retryEvery.toMillis(), radiusMetres,
                maxRadiusMetres, candidates, onEmpty == OnEmpty.KEEP_LOOKING,
                assignment == Assignment.BATCHED && engine == EngineOption.WORKFLOW);
    }

    public record Rules(long offerWindowMillis, long batchWindowMillis, long retryMillis, int radiusMetres,
                        int maxRadiusMetres, int candidates, boolean keepLooking, boolean batched) {
    }
}
