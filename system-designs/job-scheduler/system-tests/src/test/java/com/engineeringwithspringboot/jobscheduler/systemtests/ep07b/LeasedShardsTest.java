package com.engineeringwithspringboot.jobscheduler.systemtests.ep07b;

/** Each shard is one watcher's, for as long as that one keeps saying so. */
class LeasedShardsTest extends WatchersContract {

    @Override
    String watchers() {
        return "leased-shards";
    }
}
