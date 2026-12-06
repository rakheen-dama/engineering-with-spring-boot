package com.engineeringwithspringboot.contention.seats;

import org.junit.jupiter.api.Tag;

/** Expected to FAIL: groups read the same seat map and pick the same seats. */
@Tag("known-broken")
class BlockNoLockStrategyTest extends BlockBookingContractTest {

    @Override
    protected String strategy() {
        return "block-no-lock";
    }
}
