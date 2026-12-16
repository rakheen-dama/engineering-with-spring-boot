package com.engineeringwithspringboot.ml.harmfulcontent.cascade;

import org.junit.jupiter.api.Tag;

/** ❌ Every score request runs the heavy model. */
@Tag("known-broken")
class HeavyOnlyTest extends CascadeContract {

    @Override
    String scoring() {
        return "heavy-only";
    }

    @Override
    String pythonRun() {
        return "sequence";
    }
}
