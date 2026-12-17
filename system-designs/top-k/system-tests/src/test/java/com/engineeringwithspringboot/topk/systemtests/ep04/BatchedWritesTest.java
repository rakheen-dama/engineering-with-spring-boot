package com.engineeringwithspringboot.topk.systemtests.ep04;

/** Views summed in memory per (video, minute) for a second, then one upsert per (video, hour) per shard. */
class BatchedWritesTest extends WriteCostContract {

    @Override
    String ingest() {
        return "batched";
    }
}
