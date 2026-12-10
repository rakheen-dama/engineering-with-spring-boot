package com.engineeringwithspringboot.apigateway.stampede;

class CoalescedTest extends StampedeContractTest {

    @Override
    protected String strategy() {
        return "coalesced";
    }
}
