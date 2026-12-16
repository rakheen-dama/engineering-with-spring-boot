package com.engineeringwithspringboot.digitalwallet.systemtests.ep04;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ A→B locks A first, B→A locks B first: each waits for the other; after 1 s Postgres aborts one (40P01). */
@Tag("known-broken")
class RequestOrderTest extends LockOrderContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WALLET, "wallet.lock-order", "request");
    }
}
