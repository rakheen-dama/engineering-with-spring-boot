package com.engineeringwithspringboot.jobscheduler.systemtests.ep02;

import org.junit.jupiter.api.Tag;

/** ❌ Only definitions: every poll asks each of them whether it is time. */
@Tag("known-broken")
class EvaluateAllTest extends DueContract {

    @Override
    String due() {
        return "evaluate-all";
    }
}
