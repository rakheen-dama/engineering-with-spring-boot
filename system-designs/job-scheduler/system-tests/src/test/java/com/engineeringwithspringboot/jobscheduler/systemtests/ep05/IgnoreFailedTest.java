package com.engineeringwithspringboot.jobscheduler.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/** ❌ SQS said 200, and in the small print that it didn't take three of them. */
@Tag("known-broken")
class IgnoreFailedTest extends HandOverContract {

    @Override
    String handOver() {
        return "ignore-failed";
    }
}
