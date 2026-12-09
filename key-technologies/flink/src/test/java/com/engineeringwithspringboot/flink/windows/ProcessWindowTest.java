package com.engineeringwithspringboot.flink.windows;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ProcessWindowTest extends WindowStateContractTest {

    @Override
    protected String strategy() {
        return "process-window";
    }
}
