package com.engineeringwithspringboot.multistep.temporal;

import com.engineeringwithspringboot.multistep.temporal.versioning.UnversionedOrderWorkflow;
import org.junit.jupiter.api.Tag;

/** Episode 8: insert the step unconditionally and in-flight orders no longer replay. Expected to fail. */
@Tag("known-broken")
class UnversionedWorkflowReplayTest extends WorkflowReplayContractTest {

    @Override
    protected Class<? extends OrderWorkflow> newCode() {
        return UnversionedOrderWorkflow.class;
    }
}
