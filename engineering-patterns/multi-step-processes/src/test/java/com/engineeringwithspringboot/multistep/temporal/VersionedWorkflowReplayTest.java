package com.engineeringwithspringboot.multistep.temporal;

/** Episode 8: {@code Workflow.getVersion} sends old histories down the old path. */
class VersionedWorkflowReplayTest extends WorkflowReplayContractTest {

    @Override
    protected Class<? extends OrderWorkflow> newCode() {
        return OrderWorkflowImpl.class;
    }
}
