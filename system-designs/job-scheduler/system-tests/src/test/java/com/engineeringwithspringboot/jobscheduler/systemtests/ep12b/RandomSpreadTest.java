package com.engineeringwithspringboot.jobscheduler.systemtests.ep12b;

import org.junit.jupiter.api.Tag;

/** ❌ Somewhere in the window. Asked again after a crash, it says somewhere else, and now there are two next runs. */
@Tag("known-broken")
class RandomSpreadTest extends SpreadContract {

    @Override
    String spread() {
        return "random";
    }
}
