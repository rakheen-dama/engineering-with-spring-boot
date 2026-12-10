package com.engineeringwithspringboot.apigateway.routing;

class SpecificFirstTest extends RoutingContractTest {

    @Override
    protected String strategy() {
        return "specific-first";
    }
}
