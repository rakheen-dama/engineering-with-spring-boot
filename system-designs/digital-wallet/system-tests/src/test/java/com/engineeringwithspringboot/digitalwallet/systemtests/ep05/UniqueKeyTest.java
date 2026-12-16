package com.engineeringwithspringboot.digitalwallet.systemtests.ep05;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** The key is claimed first, by the unique index: duplicates wait for the original and get its answer. */
class UniqueKeyTest extends IdempotencyContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.idempotency", "unique-key");
    }
}
