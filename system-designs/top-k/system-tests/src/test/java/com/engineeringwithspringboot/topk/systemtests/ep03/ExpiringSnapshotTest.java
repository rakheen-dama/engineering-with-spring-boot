package com.engineeringwithspringboot.topk.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Snapshots are kept with a TTL. While counter-service is down nothing replaces them; when they run out, readers
 * get 503 for an answer that was only minutes old.
 */
@Tag("known-broken")
class ExpiringSnapshotTest extends CounterDownContract {

    @Override
    String onStale() {
        return "expire";
    }
}
