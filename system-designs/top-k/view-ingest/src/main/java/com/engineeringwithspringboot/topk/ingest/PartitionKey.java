package com.engineeringwithspringboot.topk.ingest;

/**
 * Episode 7: the record key, which picks the partition (Kafka hashes it), and so the shard that counts the view.
 */
public enum PartitionKey {

    /**
     * ❌ By viewer: one viewer's views stay in order, and a viral video's views spread over every partition instead
     * of heating one. But then each shard holds part of a video's count, and a shard's own top K is not a piece of
     * the global one.
     */
    VIEWER,

    /** By video: all of a video's views land on one shard, so merging the shards' top K lists is exact. */
    VIDEO;

    String of(ViewEvent view) {
        return switch (this) {
            case VIEWER -> view.viewerId();
            case VIDEO -> view.videoId();
        };
    }
}
