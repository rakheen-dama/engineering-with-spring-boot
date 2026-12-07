package com.engineeringwithspringboot.scalingwrites.placement;

import org.junit.jupiter.api.Tag;

/** Episode 6: writes spread perfectly, but every user read asks all four shards. */
@Tag("known-broken")
class ByPostPlacementTest extends PlacementContractTest {

    @Override
    protected String placementKey() {
        return "by-post";
    }
}
