package com.engineeringwithspringboot.timescaledb.tiering;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RefreshAllTest extends RollupRefreshContractTest {

    @Override
    protected String strategy() {
        return "refresh-all";
    }
}
