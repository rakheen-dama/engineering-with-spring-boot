package com.engineeringwithspringboot.jobscheduler.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/** ❌ Sent again as a new message, whose receive count says one. For ever. */
@Tag("known-broken")
class ReSendTest extends RetryContract {

    @Override
    String retry() {
        return "re-send";
    }
}
