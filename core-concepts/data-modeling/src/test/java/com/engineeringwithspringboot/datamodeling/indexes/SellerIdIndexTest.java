package com.engineeringwithspringboot.datamodeling.indexes;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SellerIdIndexTest extends ShopPageContractTest {

    @Override
    protected String strategy() {
        return "seller-id";
    }
}
