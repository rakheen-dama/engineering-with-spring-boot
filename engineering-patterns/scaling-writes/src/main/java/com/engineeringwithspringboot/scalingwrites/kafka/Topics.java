package com.engineeringwithspringboot.scalingwrites.kafka;

/**
 * Every strategy that queues writes gets its own topic, so its traffic, lag and partition
 * spread can be measured on their own.
 */
public final class Topics {

    /** Episode 3: one consumer transaction per event. */
    public static final String QUEUED = "engagement.queued";
    /** Episode 4: batched consumer, offsets stored in Postgres. */
    public static final String BATCH_LOG = "engagement.batch-log";
    /** Episode 5: the same consumer, behind admission control. */
    public static final String SHED = "engagement.shed";
    /** Episode 8: the same consumer, hot posts spread over several partitions. */
    public static final String HOT_SPLIT = "engagement.hot-split";

    /** Episode 9: raw like events from viewers, partitioned by comment. */
    public static final String LIVE_LIKES = "live.likes";
    /** Episode 9: what the root merges. One partition: there is one root. */
    public static final String LIVE_ROOT_FLAT = "live.root.flat";
    public static final String LIVE_ROOT_HIERARCHICAL = "live.root.hierarchical";
    /** Episode 9: merged counts, read by every broadcast node. */
    public static final String LIVE_SNAPSHOTS = "live.snapshots";

    /** Episode 9b: the same two hops, with write processors that read-process-write in Kafka transactions. */
    public static final String LIVE_LIKES_EXACTLY_ONCE = "live.likes.exactly-once";
    public static final String LIVE_ROOT_EXACTLY_ONCE = "live.root.exactly-once";

    private Topics() {
    }
}
