package com.engineeringwithspringboot.topk.systemtests.ep06;

import org.junit.jupiter.api.Tag;

/** ❌ Views are counted when counter-service reads them: the outage's views land in the 10:00 hour. */
@Tag("known-broken")
class ArrivalTimeTest extends EventTimeContract {

    @Override
    String time() {
        return "arrival";
    }
}
