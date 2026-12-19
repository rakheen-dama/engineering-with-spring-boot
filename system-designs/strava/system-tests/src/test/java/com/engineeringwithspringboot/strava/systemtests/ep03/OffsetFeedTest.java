package com.engineeringwithspringboot.strava.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/**
 * ❌ "Skip the first n" counts from a top that moves: each new activity pushes one already shown onto the next
 * page. And the skipped rows are read every time.
 */
@Tag("known-broken")
class OffsetFeedTest extends FeedContract {

    @Override
    String feed() {
        return "offset";
    }
}
