package com.engineeringwithspringboot.youtube.systemtests.ep06;

import org.junit.jupiter.api.Tag;

/** ❌ A new workflow id per event: each duplicate is a new run, and transcodes the whole video again. */
@Tag("known-broken")
class RandomWorkflowIdTest extends DuplicateEventContract {

    @Override
    protected String dedupe() {
        return "random-id";
    }
}
