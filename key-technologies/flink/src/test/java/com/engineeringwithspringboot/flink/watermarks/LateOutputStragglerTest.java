package com.engineeringwithspringboot.flink.watermarks;

class LateOutputStragglerTest extends StragglerContractTest {

    @Override
    protected String strategy() {
        return "bounded-late-output";
    }
}
