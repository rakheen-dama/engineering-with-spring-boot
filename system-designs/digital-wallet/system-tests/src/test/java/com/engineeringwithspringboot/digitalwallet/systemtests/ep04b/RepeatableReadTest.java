package com.engineeringwithspringboot.digitalwallet.systemtests.ep04b;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/**
 * ❌ The source's code as written: REPEATABLE READ plus SELECT ... FOR UPDATE. The first transfer commits; every
 * other one finds the payee's row changed since its snapshot and is rolled back with "could not serialize access due
 * to concurrent update" (PostgreSQL 18 docs, 13.2.2).
 */
@Tag("known-broken")
class RepeatableReadTest extends IsolationContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WALLET, "wallet.isolation", "repeatable-read");
    }
}
