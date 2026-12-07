package com.engineeringwithspringboot.realtimeupdates.resume;

/** Episode 2: every poll carries the cursor, so there is nothing to resume. */
class PollResumeTest extends ResumeContractTest {

    @Override
    protected String strategy() {
        return "poll";
    }
}
