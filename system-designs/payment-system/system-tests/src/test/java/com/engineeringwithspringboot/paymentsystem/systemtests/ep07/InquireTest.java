package com.engineeringwithspringboot.paymentsystem.systemtests.ep07;

/** The outcome is recorded as unknown and the intent stays processing; reconciliation-service asks the network what happened, and payment-service records that. */
class InquireTest extends TimeoutContract {

    @Override
    protected String option() {
        return "inquire";
    }
}
