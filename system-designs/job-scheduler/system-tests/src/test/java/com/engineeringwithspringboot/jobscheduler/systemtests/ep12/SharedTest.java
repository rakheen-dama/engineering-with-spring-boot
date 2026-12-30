package com.engineeringwithspringboot.jobscheduler.systemtests.ep12;

import org.junit.jupiter.api.Tag;

/** ❌ Four slots for everything: four reports, and nobody is left for the emails. */
@Tag("known-broken")
class SharedTest extends QueuesContract {

    @Override
    String queues() {
        return "shared";
    }
}
