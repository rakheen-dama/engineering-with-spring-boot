package com.engineeringwithspringboot.topk.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Views keyed by viewer: a video's count is split over the shards. {@code v-everywhere} is fourth on every shard
 * (10 views against three 11s), so it is in no shard's top 3, and the merge never sees its 40.
 */
@Tag("known-broken")
class ViewerKeyShardsTest extends ShardMergeContract {

    @Override
    String key() {
        return "viewer";
    }
}
