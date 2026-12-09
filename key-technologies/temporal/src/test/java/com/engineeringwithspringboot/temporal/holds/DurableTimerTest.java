package com.engineeringwithspringboot.temporal.holds;

class DurableTimerTest extends HoldContractTest {

    @Override
    String strategy() {
        return "durable-timer";
    }
}
