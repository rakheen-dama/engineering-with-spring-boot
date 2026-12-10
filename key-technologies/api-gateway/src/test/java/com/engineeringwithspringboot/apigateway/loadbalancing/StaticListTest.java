package com.engineeringwithspringboot.apigateway.loadbalancing;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class StaticListTest extends LoadBalancingContractTest {

    @Override
    protected String strategy() {
        return "static-list";
    }

    @Override
    protected String serviceId() {
        return StaticList.SERVICE;
    }
}
