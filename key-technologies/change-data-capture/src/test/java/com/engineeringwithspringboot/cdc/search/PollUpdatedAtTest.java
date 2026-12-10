package com.engineeringwithspringboot.cdc.search;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class PollUpdatedAtTest extends IndexSyncContract {

    @Override
    protected String strategy() {
        return "poll-updated-at";
    }
}
