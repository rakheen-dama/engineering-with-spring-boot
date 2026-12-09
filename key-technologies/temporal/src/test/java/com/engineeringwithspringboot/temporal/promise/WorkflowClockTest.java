package com.engineeringwithspringboot.temporal.promise;

class WorkflowClockTest extends DeliveryPromiseContractTest {

    @Override
    String strategy() {
        return "workflow-clock";
    }
}
