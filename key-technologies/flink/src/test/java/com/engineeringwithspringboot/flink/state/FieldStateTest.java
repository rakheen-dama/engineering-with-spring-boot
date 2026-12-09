package com.engineeringwithspringboot.flink.state;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class FieldStateTest extends CrashRecoveryContractTest {

    @Override
    protected String strategy() {
        return "field-state";
    }
}
