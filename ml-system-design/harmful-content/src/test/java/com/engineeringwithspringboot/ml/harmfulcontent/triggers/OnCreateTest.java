package com.engineeringwithspringboot.ml.harmfulcontent.triggers;

import org.junit.jupiter.api.Tag;

/** ❌ Scored once at upload: a post the content alone doesn't give away keeps every view it gets. */
@Tag("known-broken")
class OnCreateTest extends TriggerContract {

    @Override
    String trigger() {
        return "on-create";
    }

    @Override
    String pythonRun() {
        return "on-create";
    }
}
