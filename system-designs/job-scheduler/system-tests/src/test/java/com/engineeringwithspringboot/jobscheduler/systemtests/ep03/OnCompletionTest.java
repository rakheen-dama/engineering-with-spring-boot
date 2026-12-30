package com.engineeringwithspringboot.jobscheduler.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/** ❌ The next run is written when the last one has completed: later after a slow one, never after a failed one. */
@Tag("known-broken")
class OnCompletionTest extends NextRunContract {

    @Override
    String nextRun() {
        return "on-completion";
    }
}
