package com.engineeringwithspringboot.strava.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/** ❌ The dead zone is no problem any more; the dead battery takes the whole run. */
@Tag("known-broken")
class MemoryRecordingTest extends RecordingContract {

    @Override
    String recording() {
        return "memory";
    }

    @Override
    String sync() {
        return "idempotent";
    }
}
