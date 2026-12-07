package com.engineeringwithspringboot.longrunningtasks.overload;

class BoundedBackpressureTest extends BackpressureContractTest {

    @Override
    protected String strategyKey() {
        return "bounded";
    }
}
