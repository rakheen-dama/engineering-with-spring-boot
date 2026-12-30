package com.engineeringwithspringboot.uber.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/** ❌ The search was on a thread's stack. */
@Tag("known-broken")
class ThreadEngineTest extends SilentDriverContract {

    @Override
    String engine() {
        return "thread";
    }
}
