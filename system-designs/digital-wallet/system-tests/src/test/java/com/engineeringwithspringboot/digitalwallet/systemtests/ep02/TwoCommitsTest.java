package com.engineeringwithspringboot.digitalwallet.systemtests.ep02;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ The debit commits, the "crash" comes, the credit never does: 2,000 cents gone, a one-sided transaction. */
@Tag("known-broken")
class TwoCommitsTest extends PostingContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.WALLET, "wallet.posting", "two-commits");
    }
}
