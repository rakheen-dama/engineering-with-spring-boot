package com.engineeringwithspringboot.strava.systemtests.ep08b;

import org.junit.jupiter.api.Tag;

/** ❌ The newest point, as soon as it is here: the runner stands still between polls, then jumps. */
@Tag("known-broken")
class LatestPlaybackTest extends PlaybackContract {

    @Override
    String playback() {
        return "latest";
    }
}
