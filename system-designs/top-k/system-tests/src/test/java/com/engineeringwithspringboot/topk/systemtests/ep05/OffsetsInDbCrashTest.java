package com.engineeringwithspringboot.topk.systemtests.ep05;

/**
 * Each shard stores its partitions' next offsets in the same transaction as their counts, and the consumer starts
 * from there: the counts and the position can't disagree.
 */
class OffsetsInDbCrashTest extends CrashContract {

    @Override
    String offsets() {
        return "database";
    }
}
