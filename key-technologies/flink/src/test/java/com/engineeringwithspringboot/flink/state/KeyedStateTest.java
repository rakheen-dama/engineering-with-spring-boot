package com.engineeringwithspringboot.flink.state;

class KeyedStateTest extends CrashRecoveryContractTest {

    @Override
    protected String strategy() {
        return "keyed-state";
    }
}
