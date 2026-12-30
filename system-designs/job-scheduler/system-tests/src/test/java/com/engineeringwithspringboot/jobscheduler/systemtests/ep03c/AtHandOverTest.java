package com.engineeringwithspringboot.jobscheduler.systemtests.ep03c;

import org.junit.jupiter.api.Tag;

/** ❌ Looks for a run that is going when this one is handed over, long before either has begun. */
@Tag("known-broken")
class AtHandOverTest extends OverlapContract {

    @Override
    String overlap() {
        return "at-hand-over";
    }
}
