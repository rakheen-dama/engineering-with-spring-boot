package com.engineeringwithspringboot.uber.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/** ❌ The message of an offer that was declined long ago ends the next one early. */
@Tag("known-broken")
class DelayQueueNaiveTest extends SilentDriverContract {

    @Override
    String engine() {
        return "delay-queue-naive";
    }
}
