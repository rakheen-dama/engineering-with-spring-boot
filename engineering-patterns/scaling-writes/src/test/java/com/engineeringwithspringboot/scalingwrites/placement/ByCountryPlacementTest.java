package com.engineeringwithspringboot.scalingwrites.placement;

import org.junit.jupiter.api.Tag;

/** Episode 6: countries are not equal in size: a few shards take most of the writes. */
@Tag("known-broken")
class ByCountryPlacementTest extends PlacementContractTest {

    @Override
    protected String placementKey() {
        return "by-country";
    }
}
