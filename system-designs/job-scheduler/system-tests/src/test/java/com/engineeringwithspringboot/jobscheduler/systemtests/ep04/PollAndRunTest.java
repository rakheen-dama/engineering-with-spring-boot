package com.engineeringwithspringboot.jobscheduler.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/** ❌ A poll sends what is due by then. What becomes due right after it waits for the next one. */
@Tag("known-broken")
class PollAndRunTest extends DispatchContract {

    @Override
    String dispatch() {
        return "poll-and-run";
    }
}
