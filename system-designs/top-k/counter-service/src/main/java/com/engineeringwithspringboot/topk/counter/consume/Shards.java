package com.engineeringwithspringboot.topk.counter.consume;

/**
 * Which shard counts a partition's views: partition p on shard p % shards. Each partition's views go to one shard,
 * so a shard holds a video's whole count only if the topic is keyed by video (episode 7).
 */
public record Shards(int count) {

    public int of(int partition) {
        return partition % count;
    }
}
