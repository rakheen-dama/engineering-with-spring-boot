package com.engineeringwithspringboot.strava.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/** ❌ The server does the recording: no network, no points. And a phone that died has nothing to go on with. */
@Tag("known-broken")
class OnlineRecordingTest extends RecordingContract {

    @Override
    String recording() {
        return "online";
    }

    @Override
    String sync() {
        return "append";
    }
}
