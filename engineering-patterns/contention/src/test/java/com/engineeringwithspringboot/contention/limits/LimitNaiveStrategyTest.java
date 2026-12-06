package com.engineeringwithspringboot.contention.limits;

import org.junit.jupiter.api.Tag;

/** Expected to FAIL: every tab reads the old count (write skew). */
@Tag("known-broken")
class LimitNaiveStrategyTest extends TicketLimitContractTest {

    @Override
    protected String strategy() {
        return "limit-naive";
    }
}
