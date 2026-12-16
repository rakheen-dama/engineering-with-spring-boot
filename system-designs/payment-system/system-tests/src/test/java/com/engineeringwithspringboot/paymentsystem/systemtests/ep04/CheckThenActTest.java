package com.engineeringwithspringboot.paymentsystem.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Reads the intent, checks it, then writes: two requests both see it unpaid and both go to the network. Idempotency
 * keys are ignored, so a retry is a new charge.
 */
@Tag("known-broken")
class CheckThenActTest extends RetryContract {

    @Override
    protected String option() {
        return "check-then-act";
    }
}
