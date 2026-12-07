package com.engineeringwithspringboot.realtimeupdates.resume;

/** Episode 3: every request carries the cursor, so there is nothing to resume. */
class LongPollResumeTest extends ResumeContractTest {

    @Override
    protected String strategy() {
        return "long-poll";
    }
}
