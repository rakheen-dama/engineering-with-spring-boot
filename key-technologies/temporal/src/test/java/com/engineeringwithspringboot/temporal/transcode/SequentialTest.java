package com.engineeringwithspringboot.temporal.transcode;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SequentialTest extends TranscodeContractTest {

    @Override
    String strategy() {
        return "sequential";
    }
}
