package com.engineeringwithspringboot.newsfeed.systemtests.ep04b;

import org.junit.jupiter.api.Tag;

/** ❌ Save, then queue: the crash came between the two. */
@Tag("known-broken")
class AfterSaveTest extends CrashAfterSaveContract {

    @Override
    String publish() {
        return "after-save";
    }
}
