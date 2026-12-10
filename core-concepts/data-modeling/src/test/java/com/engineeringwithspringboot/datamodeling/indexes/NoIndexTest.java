package com.engineeringwithspringboot.datamodeling.indexes;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class NoIndexTest extends ShopPageContractTest {

    @Override
    protected String strategy() {
        return "no-index";
    }
}
