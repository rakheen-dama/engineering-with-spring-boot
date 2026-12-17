package com.engineeringwithspringboot.topk.systemtests.ep02;

import org.junit.jupiter.api.Tag;

/** ❌ Every read is a computation on every shard: a hundred readers, a hundred computations. */
@Tag("known-broken")
class OnDemandReadsTest extends ReadsContract {

    @Override
    String reads() {
        return "on-demand";
    }
}
