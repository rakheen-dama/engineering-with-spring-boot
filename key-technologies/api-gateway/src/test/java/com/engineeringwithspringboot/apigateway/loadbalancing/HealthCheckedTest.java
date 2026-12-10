package com.engineeringwithspringboot.apigateway.loadbalancing;

class HealthCheckedTest extends LoadBalancingContractTest {

    @Override
    protected String strategy() {
        return "health-checked";
    }

    @Override
    protected String serviceId() {
        return HealthChecked.SERVICE;
    }
}
