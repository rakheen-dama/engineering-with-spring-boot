package com.engineeringwithspringboot.jobscheduler.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/** ❌ Marked as sent, and then not sent. */
@Tag("known-broken")
class MarkThenSendTest extends HandOverContract {

    @Override
    String handOver() {
        return "mark-then-send";
    }
}
