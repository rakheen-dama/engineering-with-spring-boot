package com.engineeringwithspringboot.jobscheduler.systemtests.ep04b;

import org.junit.jupiter.api.Tag;

/** ❌ A queue that can't hide messages, as with Kafka: a worker gets the run, and waits with it. */
@Tag("known-broken")
class InWorkerTest extends WaitingContract {

    @Override
    String waiting() {
        return "in-worker";
    }
}
