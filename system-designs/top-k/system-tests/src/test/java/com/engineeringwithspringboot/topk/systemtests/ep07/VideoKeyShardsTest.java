package com.engineeringwithspringboot.topk.systemtests.ep07;

/** Views keyed by video: each video's whole count is on one shard, and its shard's top 3 includes it. */
class VideoKeyShardsTest extends ShardMergeContract {

    @Override
    String key() {
        return "video";
    }
}
