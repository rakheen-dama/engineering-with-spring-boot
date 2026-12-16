package com.engineeringwithspringboot.youtube.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/**
 * ❌ One whole MP4 per rung. It starts quickly (a progressive download plays as it arrives), but a player streams one
 * file from start to end: when the network drops it can't move to a smaller one, and the buffer runs dry.
 */
@Tag("known-broken")
class WholeRenditionsTest extends StreamingContract {

    @Override
    protected String output() {
        return "renditions";
    }
}
