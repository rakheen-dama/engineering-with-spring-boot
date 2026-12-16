package com.engineeringwithspringboot.newsaggregator.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Every publisher every 3 hours: light on publishers, but a wire story published after a poll waits hours.
 */
@Tag("known-broken")
class FixedSlowTest extends PollingContract {

    @Override
    protected String polling() {
        return "fixed-slow";
    }
}
