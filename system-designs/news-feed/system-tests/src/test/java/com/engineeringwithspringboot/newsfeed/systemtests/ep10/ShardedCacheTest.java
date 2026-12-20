package com.engineeringwithspringboot.newsfeed.systemtests.ep10;

import org.junit.jupiter.api.Tag;

/** ❌ The post has one home among the nodes, and it gets every read. */
@Tag("known-broken")
class ShardedCacheTest extends ViralPostContract {

    @Override
    String cache() {
        return "sharded";
    }
}
