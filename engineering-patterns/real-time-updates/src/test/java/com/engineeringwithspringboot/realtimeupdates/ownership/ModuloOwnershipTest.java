package com.engineeringwithspringboot.realtimeupdates.ownership;

import org.junit.jupiter.api.Tag;

/** Episode 7: hash mod N puts each room on one owner, but 3 -> 4 instances moves about 75% of the rooms. Expected to FAIL. */
@Tag("known-broken")
class ModuloOwnershipTest extends OwnershipContractTest {

    @Override
    protected String fanout() {
        return "modulo";
    }
}
