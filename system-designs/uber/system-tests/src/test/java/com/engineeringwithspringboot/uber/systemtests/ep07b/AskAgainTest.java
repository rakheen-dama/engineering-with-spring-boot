package com.engineeringwithspringboot.uber.systemtests.ep07b;

import org.junit.jupiter.api.Tag;

/** ❌ The window has ended, so the driver is free: the nearest one, for the next rider too. */
@Tag("known-broken")
class AskAgainTest extends SameSilenceContract {

    @Override
    String noAnswer() {
        return "ask-again";
    }
}
