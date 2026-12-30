package com.engineeringwithspringboot.uber.systemtests.ep07;

/** The loop, written down as it goes. */
class WorkflowEngineTest extends SilentDriverContract {

    @Override
    String engine() {
        return "workflow";
    }
}
