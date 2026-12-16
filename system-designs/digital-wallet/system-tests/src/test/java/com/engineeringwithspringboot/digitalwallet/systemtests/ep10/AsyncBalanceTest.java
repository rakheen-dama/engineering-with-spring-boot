package com.engineeringwithspringboot.digitalwallet.systemtests.ep10;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** Modern Treasury's fix: unchecked credits are queued and applied in batches; nobody locks the merchant. */
class AsyncBalanceTest extends HotAccountContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.hot-accounts", "async-balance");
    }
}
