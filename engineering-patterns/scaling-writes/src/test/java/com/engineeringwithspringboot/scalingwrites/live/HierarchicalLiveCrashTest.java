package com.engineeringwithspringboot.scalingwrites.live;

import org.junit.jupiter.api.Tag;

/** Episode 9b: at-least-once to the root, so the redelivered window is added twice. */
@Tag("known-broken")
class HierarchicalLiveCrashTest extends LiveCrashContractTest {

    @Override
    protected String strategyKey() {
        return "live-hierarchical";
    }
}
