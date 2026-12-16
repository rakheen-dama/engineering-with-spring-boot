package com.engineeringwithspringboot.paymentsystem.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/** ❌ A timeout is recorded as a decline. The customer pays again, and the first approval, whose answer was lost, stands: charged twice. */
@Tag("known-broken")
class TimeoutFailsTest extends TimeoutContract {

    @Override
    protected String option() {
        return "fail";
    }
}
