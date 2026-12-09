package com.engineeringwithspringboot.flink.watermarks;

class LateOutputOutOfOrderTest extends OutOfOrderContractTest {

    @Override
    protected String strategy() {
        return "bounded-late-output";
    }
}
