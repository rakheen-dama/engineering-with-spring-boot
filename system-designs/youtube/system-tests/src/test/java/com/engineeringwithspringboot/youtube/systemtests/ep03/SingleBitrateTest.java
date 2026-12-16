package com.engineeringwithspringboot.youtube.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/**
 * ❌ HLS segments per rung, but no multivariant playlist: the player loads the one media playlist it chose at the
 * start (by device and bandwidth) and stays on it. When the network drops, it stalls like a whole file would.
 */
@Tag("known-broken")
class SingleBitrateTest extends StreamingContract {

    @Override
    protected String output() {
        return "segments";
    }
}
