package com.engineeringwithspringboot.postgres.auction;

class ForUpdateTest extends BiddingContractTest {

    @Override
    protected String strategy() {
        return "for-update";
    }
}
