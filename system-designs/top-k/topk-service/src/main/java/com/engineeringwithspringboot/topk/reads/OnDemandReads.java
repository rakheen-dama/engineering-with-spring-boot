package com.engineeringwithspringboot.topk.reads;

/**
 * ❌ Episode 2: every read asks counter-service, which queries every shard. Exact and fresh; the databases do one
 * top-K computation per reader, so readers and the write path compete for the same shards.
 */
final class OnDemandReads implements Reads {

    private final CounterClient counter;

    OnDemandReads(CounterClient counter) {
        this.counter = counter;
    }

    @Override
    public TopK read(Window window, int k) {
        return counter.topK(window, k);
    }
}
