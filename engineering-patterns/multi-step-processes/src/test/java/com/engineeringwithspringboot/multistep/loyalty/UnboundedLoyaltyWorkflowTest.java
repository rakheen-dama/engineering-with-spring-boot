package com.engineeringwithspringboot.multistep.loyalty;

import org.junit.jupiter.api.Tag;

/** Episode 9: the history outgrows the server's limit and the workflow is terminated. Expected to fail. */
@Tag("known-broken")
class UnboundedLoyaltyWorkflowTest extends LoyaltyContractTest {

    @Override
    protected Class<? extends LoyaltyWorkflow> implementation() {
        return UnboundedLoyaltyWorkflow.class;
    }
}
