package com.engineeringwithspringboot.digitalwallet.systemtests.ep12;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ PREPARE TRANSACTION on both shards: no money lost, but a coordinator crash leaves the payer's row locked. */
@Tag("known-broken")
class TwoPhaseCommitTest extends CrossShardContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.cross-shard", "two-phase");
    }
}
