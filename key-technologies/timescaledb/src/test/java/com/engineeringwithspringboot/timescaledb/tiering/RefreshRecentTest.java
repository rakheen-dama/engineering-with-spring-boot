package com.engineeringwithspringboot.timescaledb.tiering;

class RefreshRecentTest extends RollupRefreshContractTest {

    @Override
    protected String strategy() {
        return "refresh-recent";
    }
}
