package com.engineeringwithspringboot.digitalwallet.systemtests.ep12;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** Two local transactions and a relay that delivers (or compensates) until done. */
class SagaTest extends CrossShardContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.cross-shard", "saga");
    }
}
