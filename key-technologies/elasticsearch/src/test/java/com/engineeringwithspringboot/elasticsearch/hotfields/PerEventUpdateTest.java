package com.engineeringwithspringboot.elasticsearch.hotfields;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class PerEventUpdateTest extends LikeCounterContractTest {

    @Override
    protected String strategy() {
        return "per-event-update";
    }
}
