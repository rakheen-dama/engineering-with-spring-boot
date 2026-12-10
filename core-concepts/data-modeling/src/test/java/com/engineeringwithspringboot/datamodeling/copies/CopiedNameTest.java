package com.engineeringwithspringboot.datamodeling.copies;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class CopiedNameTest extends SellerNameContractTest {

    @Override
    protected String strategy() {
        return "copied-name";
    }
}
