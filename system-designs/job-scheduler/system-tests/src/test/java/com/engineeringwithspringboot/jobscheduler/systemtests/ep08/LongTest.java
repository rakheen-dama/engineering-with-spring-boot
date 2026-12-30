package com.engineeringwithspringboot.jobscheduler.systemtests.ep08;

import org.junit.jupiter.api.Tag;

/** ❌ An hour, to be on the safe side: that is how long a dead worker's run is missing. */
@Tag("known-broken")
class LongTest extends VisibilityContract {

    @Override
    String visibility() {
        return "long";
    }
}
