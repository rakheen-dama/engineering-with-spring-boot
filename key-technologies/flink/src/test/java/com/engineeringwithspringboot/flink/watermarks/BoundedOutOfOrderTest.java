package com.engineeringwithspringboot.flink.watermarks;

class BoundedOutOfOrderTest extends OutOfOrderContractTest {

    @Override
    protected String strategy() {
        return "bounded";
    }
}
