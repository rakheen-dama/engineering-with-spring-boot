package com.engineeringwithspringboot.contention.holds;

/** One database, one transaction: the crash rolls back and Alice's hold survives. */
class DatabaseLeaseCrashTest extends ConfirmCrashContractTest {

    @Override
    protected String strategy() {
        return "lease-db";
    }
}
