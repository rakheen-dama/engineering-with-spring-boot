package com.engineeringwithspringboot.flink.scaling;

class SaltedTest extends HotKeyContractTest {

    @Override
    protected String strategy() {
        return "salted";
    }
}
