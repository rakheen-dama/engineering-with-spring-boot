package com.engineeringwithspringboot.digitalwallet.systemtests.ep11;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ Every balance read on the replica: right after a transfer, the payer sees the balance from before it. */
@Tag("known-broken")
class ReplicaReadsTest extends BalanceReadsContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.balance-reads", "replica");
    }
}
