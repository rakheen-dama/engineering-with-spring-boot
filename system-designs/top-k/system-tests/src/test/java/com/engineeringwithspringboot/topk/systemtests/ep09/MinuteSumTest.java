package com.engineeringwithspringboot.topk.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/** ❌ Exact, by summing the window's 12,000 minute rows at every refresh. */
@Tag("known-broken")
class MinuteSumTest extends RollingHourContract {

    @Override
    String rollingHour() {
        return "minute-sum";
    }
}
