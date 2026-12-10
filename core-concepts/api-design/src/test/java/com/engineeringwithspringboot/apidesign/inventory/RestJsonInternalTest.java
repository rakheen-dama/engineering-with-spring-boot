package com.engineeringwithspringboot.apidesign.inventory;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RestJsonInternalTest extends InternalCallContractTest {

    @Override
    protected String strategy() {
        return "rest-json";
    }
}
