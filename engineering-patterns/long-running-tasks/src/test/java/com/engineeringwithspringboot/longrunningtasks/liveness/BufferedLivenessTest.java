package com.engineeringwithspringboot.longrunningtasks.liveness;

class BufferedLivenessTest extends LivenessContractTest {

    @Override
    protected String strategyKey() {
        return "buffered";
    }
}
