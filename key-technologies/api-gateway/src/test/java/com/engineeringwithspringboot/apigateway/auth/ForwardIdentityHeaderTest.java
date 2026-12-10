package com.engineeringwithspringboot.apigateway.auth;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ForwardIdentityHeaderTest extends AuthContractTest {

    @Override
    protected String strategy() {
        return "forward-identity-header";
    }
}
