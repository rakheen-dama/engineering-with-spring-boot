package com.engineeringwithspringboot.digitalwallet.systemtests.ep03;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

class ForUpdateTest extends LockingContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WALLET, "wallet.locking", "for-update");
    }
}
