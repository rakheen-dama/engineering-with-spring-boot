package com.engineeringwithspringboot.postgres.auction;

class OccVersionTest extends BiddingContractTest {

    @Override
    protected String strategy() {
        return "occ-version";
    }
}
