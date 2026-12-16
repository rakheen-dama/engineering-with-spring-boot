package com.engineeringwithspringboot.digitalwallet.systemtests.ep05;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ The source's check-then-insert: concurrent duplicates get 500s (23505), a reused key gets the old answer. */
@Tag("known-broken")
class CheckFirstTest extends IdempotencyContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.idempotency", "check-first");
    }
}
