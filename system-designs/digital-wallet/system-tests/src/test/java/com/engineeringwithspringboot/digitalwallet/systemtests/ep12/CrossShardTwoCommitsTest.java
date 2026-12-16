package com.engineeringwithspringboot.digitalwallet.systemtests.ep12;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ Episode 2's mistake across databases: a crash between the shards' commits loses the money. */
@Tag("known-broken")
class CrossShardTwoCommitsTest extends CrossShardContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.WALLET, "wallet.cross-shard", "two-commits");
    }
}
