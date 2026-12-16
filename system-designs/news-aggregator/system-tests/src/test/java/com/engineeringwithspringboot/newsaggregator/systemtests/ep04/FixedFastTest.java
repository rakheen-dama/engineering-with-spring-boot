package com.engineeringwithspringboot.newsaggregator.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Every publisher every 5 minutes, unconditionally: fresh, but weeklies are asked 72 times in six hours and
 * every poll downloads the whole feed.
 */
@Tag("known-broken")
class FixedFastTest extends PollingContract {

    @Override
    protected String polling() {
        return "fixed-fast";
    }
}
