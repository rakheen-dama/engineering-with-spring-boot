package com.engineeringwithspringboot.digitalwallet.systemtests.ep11;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** A write's WAL position travels with the client; a read goes to the replica once it has replayed that far. */
class ReplicaLsnTest extends BalanceReadsContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.balance-reads", "replica-lsn");
    }
}
