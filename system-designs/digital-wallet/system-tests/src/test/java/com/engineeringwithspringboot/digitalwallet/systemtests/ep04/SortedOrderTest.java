package com.engineeringwithspringboot.digitalwallet.systemtests.ep04;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

class SortedOrderTest extends LockOrderContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WALLET, "wallet.lock-order", "sorted");
    }
}
