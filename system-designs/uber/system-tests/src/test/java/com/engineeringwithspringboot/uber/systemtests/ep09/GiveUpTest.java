package com.engineeringwithspringboot.uber.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/** ❌ "I found nobody" is passed on as "there is nobody". */
@Tag("known-broken")
class GiveUpTest extends NobodyYetContract {

    @Override
    String onEmpty() {
        return "give-up";
    }
}
