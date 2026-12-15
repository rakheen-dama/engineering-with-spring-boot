package com.engineeringwithspringboot.webhooks.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/** ❌ The new secret replaces the old one at once: receivers that haven't switched reject everything. */
@Tag("known-broken")
class ImmediateRotationTest extends RotationContract {

    @Override
    protected String rotation() {
        return "immediate";
    }
}
