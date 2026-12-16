package com.engineeringwithspringboot.paymentsystem.systemtests.ep10;

/**
 * Journals unique by event, whose entries sum to zero; the network's receivable is a clearing account that each
 * settled charge brings back to zero.
 */
class DoubleEntryTest extends LedgerContract {

    @Override
    protected String option() {
        return "double-entry";
    }
}
