package com.engineeringwithspringboot.newsaggregator.systemtests.ep04;

/**
 * ✅ Each publisher as often as it publishes (5 min, 15 min, 2 h), and every poll conditional: fresh where it
 * matters, and an unchanged feed costs a 304.
 */
class TieredConditionalTest extends PollingContract {

    @Override
    protected String polling() {
        return "tiered-conditional";
    }
}
