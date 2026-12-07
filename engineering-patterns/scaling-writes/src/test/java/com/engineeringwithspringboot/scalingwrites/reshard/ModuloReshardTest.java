package com.engineeringwithspringboot.scalingwrites.reshard;

import org.junit.jupiter.api.Tag;

/** Episode 7: routing flips before the data arrives, so reads miss and likes fail. */
@Tag("known-broken")
class ModuloReshardTest extends ReshardContractTest {

    @Override
    protected String strategyKey() {
        return "modulo";
    }
}
