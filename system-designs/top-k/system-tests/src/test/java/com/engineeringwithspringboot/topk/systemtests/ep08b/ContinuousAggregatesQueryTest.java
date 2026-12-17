package com.engineeringwithspringboot.topk.systemtests.ep08b;

import com.engineeringwithspringboot.topk.systemtests.ep08.WindowQueryContract;

/**
 * Episode 8b: episode 8's contract, with TimescaleDB keeping the day and month rollups as continuous aggregates
 * (day from hours, month from days), refreshed before each read and indexed like episode 8's tables.
 */
class ContinuousAggregatesQueryTest extends WindowQueryContract {

    @Override
    protected String windows() {
        return "continuous-aggregates";
    }
}
