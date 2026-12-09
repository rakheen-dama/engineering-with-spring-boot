package com.engineeringwithspringboot.postgres.auction;

class SerializableRetryTest extends BiddingContractTest {

    @Override
    protected String strategy() {
        return "serializable-retry";
    }
}
