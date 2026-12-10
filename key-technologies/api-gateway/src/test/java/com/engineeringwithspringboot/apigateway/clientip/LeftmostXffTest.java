package com.engineeringwithspringboot.apigateway.clientip;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class LeftmostXffTest extends ClientIpContractTest {

    @Override
    protected String strategy() {
        return "leftmost-xff";
    }
}
