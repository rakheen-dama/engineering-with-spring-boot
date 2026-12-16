package com.engineeringwithspringboot.paymentsystem.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/**
 * ❌ One database transaction around the whole charge: each waiting charge holds a connection, the pool runs dry, and
 * a status read waits for a connection until it times out (503).
 */
@Tag("known-broken")
class InTransactionCallTest extends SlowNetworkContract {

    @Override
    protected String option() {
        return "in-transaction";
    }
}
