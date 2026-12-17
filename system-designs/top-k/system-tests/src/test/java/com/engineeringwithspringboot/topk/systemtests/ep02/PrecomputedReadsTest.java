package com.engineeringwithspringboot.topk.systemtests.ep02;

/**
 * Readers get counter-service's newest snapshot from Redis: no computation per read, and a late view is in the next
 * snapshot.
 */
class PrecomputedReadsTest extends ReadsContract {

    @Override
    String reads() {
        return "precomputed";
    }
}
