package com.engineeringwithspringboot.ml.featureengineering.drift;

import org.junit.jupiter.api.Tag;

/** ❌ The new scale goes straight into the model. */
@Tag("known-broken")
class UnguardedTest extends DriftContract {

    @Override
    String guard() {
        return "unguarded";
    }
}
