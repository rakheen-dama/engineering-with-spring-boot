package com.engineeringwithspringboot.datamodeling.copies;

class NormalizedTest extends SellerNameContractTest {

    @Override
    protected String strategy() {
        return "normalized";
    }
}
