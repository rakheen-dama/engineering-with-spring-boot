package com.engineeringwithspringboot.realtimeupdates.resume;

import org.junit.jupiter.api.Tag;

/** Episode 4: ignores Last-Event-ID, so what was posted while the client was away is lost. Expected to FAIL. */
@Tag("known-broken")
class NaiveSseResumeTest extends ResumeContractTest {

    @Override
    protected String strategy() {
        return "sse-naive";
    }
}
