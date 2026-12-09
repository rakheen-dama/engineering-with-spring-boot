package com.engineeringwithspringboot.postgres.auction;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ReadCheckWriteTest extends BiddingContractTest {

    @Override
    protected String strategy() {
        return "read-check-write";
    }
}
