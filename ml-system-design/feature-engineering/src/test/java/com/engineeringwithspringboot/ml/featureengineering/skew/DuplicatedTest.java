package com.engineeringwithspringboot.ml.featureengineering.skew;

import org.junit.jupiter.api.Tag;

/** ❌ The features written a second time, by hand, for serving. */
@Tag("known-broken")
class DuplicatedTest extends ParityContract {

    @Override
    String features() {
        return "duplicated";
    }
}
