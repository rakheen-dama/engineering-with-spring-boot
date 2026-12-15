package com.engineeringwithspringboot.webhooks.systemtests.ep02;

import org.junit.jupiter.api.Tag;

/** ❌ Commit, then send: the crash in between loses the event for good. */
@Tag("known-broken")
class DualWritePublishTest extends PublishContract {

    @Override
    protected String publish() {
        return "dual-write";
    }
}
