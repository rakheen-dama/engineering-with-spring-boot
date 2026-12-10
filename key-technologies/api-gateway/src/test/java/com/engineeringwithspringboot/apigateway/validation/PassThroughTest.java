package com.engineeringwithspringboot.apigateway.validation;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class PassThroughTest extends ValidationContractTest {

    @Override
    protected String strategy() {
        return "pass-through";
    }
}
