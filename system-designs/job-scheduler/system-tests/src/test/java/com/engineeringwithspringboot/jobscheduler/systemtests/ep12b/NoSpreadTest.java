package com.engineeringwithspringboot.jobscheduler.systemtests.ep12b;

import org.junit.jupiter.api.Tag;

/** ❌ On the dot, all of them. */
@Tag("known-broken")
class NoSpreadTest extends SpreadContract {

    @Override
    String spread() {
        return "none";
    }
}
