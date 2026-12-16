package com.engineeringwithspringboot.digitalwallet.systemtests.ep05;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ The key is ignored: the retry is a second transfer. */
@Tag("known-broken")
class NoIdempotencyTest extends IdempotencyContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.idempotency", "none");
    }
}
