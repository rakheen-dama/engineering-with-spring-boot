package com.engineeringwithspringboot.youtube.systemtests.ep08;

import org.junit.jupiter.api.Tag;

/** ❌ Viewers stream straight from object storage: every viewer's every file is a request to the origin. */
@Tag("known-broken")
class OriginTest extends PlaybackOriginContract {

    @Override
    protected String playback() {
        return "origin";
    }
}
