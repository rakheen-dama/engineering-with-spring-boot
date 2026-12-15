package com.engineeringwithspringboot.webhooks.systemtests.ep08;

/** ✅ A change applies only if its version is newer than the one stored. */
class VersionCheckTest extends OrderingContract {

    @Override
    protected String apply() {
        return "version-check";
    }
}
