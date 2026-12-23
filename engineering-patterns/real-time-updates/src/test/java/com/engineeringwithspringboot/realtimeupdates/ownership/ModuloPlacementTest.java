package com.engineeringwithspringboot.realtimeupdates.ownership;

import org.junit.jupiter.api.Tag;

/** Episode 7: hash mod N; 3 -> 4 instances moves about 75% of the rooms. Expected to FAIL. */
@Tag("known-broken")
class ModuloPlacementTest extends PlacementContractTest {

    @Override
    protected Placement placement() {
        return new ModuloPlacement();
    }
}
