package com.engineeringwithspringboot.ml.harmfulcontent.cascade;

import org.junit.jupiter.api.Tag;

/** ❌ Only the distilled linear model: at 97.5% precision it removes a fraction of what the heavy model does. */
@Tag("known-broken")
class LightOnlyTest extends CascadeContract {

    @Override
    String scoring() {
        return "light-only";
    }

    @Override
    String pythonRun() {
        return "light-only";
    }
}
