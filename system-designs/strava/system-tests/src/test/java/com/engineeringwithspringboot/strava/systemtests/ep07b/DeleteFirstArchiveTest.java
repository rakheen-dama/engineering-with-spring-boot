package com.engineeringwithspringboot.strava.systemtests.ep07b;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Take the routes out of Postgres, then put them in storage: a crash in between takes the only copies with it.
 */
@Tag("known-broken")
class DeleteFirstArchiveTest extends ArchiveContract {

    @Override
    String archive() {
        return "delete-first";
    }
}
