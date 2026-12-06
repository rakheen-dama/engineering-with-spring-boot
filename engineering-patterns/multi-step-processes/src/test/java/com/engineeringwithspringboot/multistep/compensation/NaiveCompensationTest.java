package com.engineeringwithspringboot.multistep.compensation;

import org.junit.jupiter.api.Tag;

/** Episode 1: the catch block marks the order FAILED and keeps the money. Expected to fail. */
@Tag("known-broken")
class NaiveCompensationTest extends CompensationContractTest {

    @Override
    protected String strategy() {
        return "naive";
    }
}
