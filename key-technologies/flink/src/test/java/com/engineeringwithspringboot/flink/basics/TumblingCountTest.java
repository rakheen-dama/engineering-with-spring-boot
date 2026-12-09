package com.engineeringwithspringboot.flink.basics;

class TumblingCountTest extends ClickCountContractTest {

    @Override
    protected String strategy() {
        return "tumbling";
    }
}
