package com.engineeringwithspringboot.longrunningtasks.mixed;

import org.junit.jupiter.api.Tag;

/** Expected to FAIL (episode 7): the three long exports take all three workers; the short ones queue behind them for 4 s. */
@Tag("known-broken")
class BoundedMixedWorkloadTest extends MixedWorkloadContractTest {

    @Override
    protected String strategyKey() {
        return "bounded";
    }
}
