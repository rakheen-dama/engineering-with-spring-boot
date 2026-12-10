package com.engineeringwithspringboot.apigateway.validation;

class ValidateAtEdgeTest extends ValidationContractTest {

    @Override
    protected String strategy() {
        return "validate-at-edge";
    }
}
