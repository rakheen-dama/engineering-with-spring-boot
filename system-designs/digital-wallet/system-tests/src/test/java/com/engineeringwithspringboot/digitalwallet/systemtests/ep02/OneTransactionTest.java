package com.engineeringwithspringboot.digitalwallet.systemtests.ep02;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

class OneTransactionTest extends PostingContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WALLET, "wallet.posting", "one-transaction");
    }
}
