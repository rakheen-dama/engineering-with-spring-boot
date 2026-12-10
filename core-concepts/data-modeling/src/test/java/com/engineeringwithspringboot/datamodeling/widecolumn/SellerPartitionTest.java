package com.engineeringwithspringboot.datamodeling.widecolumn;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SellerPartitionTest extends ShopPartitionsContractTest {

    @Override
    protected String strategy() {
        return "seller-partition";
    }
}
