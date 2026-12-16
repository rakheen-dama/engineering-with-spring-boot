package com.engineeringwithspringboot.digitalwallet.systemtests.ep04b;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

class ReadCommittedTest extends IsolationContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WALLET, "wallet.isolation", "read-committed");
    }
}
