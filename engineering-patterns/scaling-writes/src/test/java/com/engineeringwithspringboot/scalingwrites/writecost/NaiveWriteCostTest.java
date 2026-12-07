package com.engineeringwithspringboot.scalingwrites.writecost;

import org.junit.jupiter.api.Tag;

/** Episode 1: correct counts, but every like rewrites a 1 KB row and four indexes. */
@Tag("known-broken")
class NaiveWriteCostTest extends WriteCostContractTest {

    @Override
    protected String strategyKey() {
        return "naive";
    }
}
