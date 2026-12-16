package com.engineeringwithspringboot.digitalwallet.systemtests.ep03;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ Both read 5,000, both pass the check, both write: 10,000 sent from 5,000, and a balance that lies. */
@Tag("known-broken")
class NoLockTest extends LockingContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WALLET, "wallet.locking", "none");
    }
}
