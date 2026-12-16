package com.engineeringwithspringboot.youtube.systemtests.ep06;

import org.junit.jupiter.api.Tag;

/**
 * ❌ The video's id as the workflow id, with Temporal's default reuse policy (Allow Duplicate). The duplicate during
 * processing is refused (one open run per id); the one after it finished starts a second run.
 */
@Tag("known-broken")
class VideoIdReuseTest extends DuplicateEventContract {

    @Override
    protected String dedupe() {
        return "video-id";
    }
}
