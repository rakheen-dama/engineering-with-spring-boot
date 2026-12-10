package com.engineeringwithspringboot.apigateway.clientip;

class TrustedHopsTest extends ClientIpContractTest {

    @Override
    protected String strategy() {
        return "trusted-hops";
    }
}
