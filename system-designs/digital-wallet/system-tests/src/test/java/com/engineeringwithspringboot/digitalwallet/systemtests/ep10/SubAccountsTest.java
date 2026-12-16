package com.engineeringwithspringboot.digitalwallet.systemtests.ep10;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** The source's fix: credits go to the merchant's sub-accounts in turn. */
class SubAccountsTest extends HotAccountContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.hot-accounts", "sub-accounts");
    }
}
