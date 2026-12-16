package com.engineeringwithspringboot.youtube.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/** ❌ One presigned PUT for the whole file: storage keeps nothing of a request that didn't finish, so it starts over. */
@Tag("known-broken")
class SinglePutTest extends ResumableUploadContract {

    @Override
    protected String mode() {
        return "single-put";
    }
}
