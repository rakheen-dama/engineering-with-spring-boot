package com.engineeringwithspringboot.jobscheduler.systemtests.ep08;

/** Three seconds, and another three as long as the worker says that it is still at it. */
class HeartbeatTest extends VisibilityContract {

    @Override
    String visibility() {
        return "heartbeat";
    }
}
