package com.engineeringwithspringboot.digitalwallet.systemtests.ep10;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ Every credit to the merchant locks its one row: transfers into it queue. */
@Tag("known-broken")
class LockedHotAccountTest extends HotAccountContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.hot-accounts", "locked");
    }
}
