package com.engineeringwithspringboot.multistep.loyalty;

/** Episode 9: Continue-As-New keeps every run's history short and every order credited. */
class LoyaltyWorkflowTest extends LoyaltyContractTest {

    @Override
    protected Class<? extends LoyaltyWorkflow> implementation() {
        return LoyaltyWorkflowImpl.class;
    }
}
