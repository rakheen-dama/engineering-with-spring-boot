package com.engineeringwithspringboot.jobscheduler.systemtests.ep08;

import org.junit.jupiter.api.Tag;

/** ❌ Three seconds, whatever the run: the long one appears again while it is being done. */
@Tag("known-broken")
class ShortTest extends VisibilityContract {

    @Override
    String visibility() {
        return "short";
    }
}
