package com.engineeringwithspringboot.jobscheduler.systemtests.ep10;

import org.junit.jupiter.api.Tag;

/** ❌ Every attempt sends an email. */
@Tag("known-broken")
class NoneTest extends EffectsContract {

    @Override
    String effects() {
        return "none";
    }
}
