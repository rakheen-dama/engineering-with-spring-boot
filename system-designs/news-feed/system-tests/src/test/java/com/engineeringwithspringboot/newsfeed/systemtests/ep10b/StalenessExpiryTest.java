package com.engineeringwithspringboot.newsfeed.systemtests.ep10b;

/** Copies live no longer than the requirements allow a reader to be behind. */
class StalenessExpiryTest extends EditContract {

    @Override
    String expiry() {
        return "staleness";
    }
}
