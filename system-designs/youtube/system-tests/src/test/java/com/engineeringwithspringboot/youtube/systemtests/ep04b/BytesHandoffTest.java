package com.engineeringwithspringboot.youtube.systemtests.ep04b;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Each transcode returns its segment's bytes, and packaging receives them all: the history grows with the video, and
 * the packaging step's input (every segment at once) is over Temporal's 2 MB payload limit.
 */
@Tag("known-broken")
class BytesHandoffTest extends HandoffContract {

    @Override
    protected String handoff() {
        return "bytes";
    }
}
