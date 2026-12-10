package com.engineeringwithspringboot.apigateway.routing;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class CatchAllFirstTest extends RoutingContractTest {

    @Override
    protected String strategy() {
        return "catch-all-first";
    }
}
