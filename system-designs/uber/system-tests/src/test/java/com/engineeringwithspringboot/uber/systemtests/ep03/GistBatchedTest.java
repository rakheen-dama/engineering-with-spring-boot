package com.engineeringwithspringboot.uber.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/** ❌ Searches are cheap now. But pings still go to the log, and until the next batch nobody has moved. */
@Tag("known-broken")
class GistBatchedTest extends NearbyContract {

    @Override
    String store() {
        return "gist-batched";
    }
}
