package com.engineeringwithspringboot.topk.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/** ❌ "The last 60 minutes" answered with the last clock hour, 09:00-10:00: v-peaked leads, v-rising is absent. */
@Tag("known-broken")
class TumblingRollingHourTest extends RollingHourContract {

    @Override
    String rollingHour() {
        return "tumbling";
    }
}
