package com.engineeringwithspringboot.jobscheduler.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/** ❌ Everything that is due in the same hour has the same partition key. */
@Tag("known-broken")
class HourTest extends RunKeyContract {

    @Override
    String runKey() {
        return "hour";
    }
}
