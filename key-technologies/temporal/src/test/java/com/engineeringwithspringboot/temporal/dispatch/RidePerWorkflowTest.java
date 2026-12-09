package com.engineeringwithspringboot.temporal.dispatch;

class RidePerWorkflowTest extends DispatchContractTest {

    @Override
    String strategy() {
        return "ride-per-workflow";
    }
}
