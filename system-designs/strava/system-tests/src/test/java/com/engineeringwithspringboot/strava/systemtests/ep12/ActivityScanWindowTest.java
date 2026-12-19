package com.engineeringwithspringboot.strava.systemtests.ep12;

import org.junit.jupiter.api.Tag;

/** ❌ Right, and every reader fetches every activity of the week. */
@Tag("known-broken")
class ActivityScanWindowTest extends WindowContract {

    @Override
    String window() {
        return "activity-scan";
    }
}
