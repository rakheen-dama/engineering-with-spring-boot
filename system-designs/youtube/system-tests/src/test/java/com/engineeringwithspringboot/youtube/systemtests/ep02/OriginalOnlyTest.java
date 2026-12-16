package com.engineeringwithspringboot.youtube.systemtests.ep02;

import org.junit.jupiter.api.Tag;

/** ❌ The upload, published as it is: no device here plays MPEG-4 Part 2 and MP3 in AVI. */
@Tag("known-broken")
class OriginalOnlyTest extends PlayableFormatsContract {

    @Override
    protected String output() {
        return "original";
    }
}
