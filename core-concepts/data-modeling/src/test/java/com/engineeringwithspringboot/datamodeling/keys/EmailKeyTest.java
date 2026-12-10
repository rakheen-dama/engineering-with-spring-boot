package com.engineeringwithspringboot.datamodeling.keys;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class EmailKeyTest extends KeyContractTest {

    @Override
    protected String strategy() {
        return "email-key";
    }
}
