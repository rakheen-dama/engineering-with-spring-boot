package com.engineeringwithspringboot.apigateway.invalidation;

class GenerationFillTest extends InvalidationRaceContractTest {

    @Override
    protected String strategy() {
        return "generation-fill";
    }
}
