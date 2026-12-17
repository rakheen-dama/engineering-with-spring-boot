package com.engineeringwithspringboot.topk.systemtests.ep08;

import org.junit.jupiter.api.Tag;

/** ❌ Every window summed from its hour rows at read time: the month's top 10 reads all its (video, hour) rows. */
@Tag("known-broken")
class HourRowsQueryTest extends WindowQueryContract {

    @Override
    protected String windows() {
        return "hour-rows";
    }
}
