package com.engineeringwithspringboot.ml.featureengineering.freshness;

import org.junit.jupiter.api.Tag;

/** ❌ The burst comes after last night's batch; tonight's batch computes a one-hour window at midnight. */
@Tag("known-broken")
class DailyBatchTest extends FreshnessContract {

    @Override
    String source() {
        return "daily-batch";
    }
}
