package com.engineeringwithspringboot.strava.systemtests.ep06;

import org.junit.jupiter.api.Tag;

/** ❌ A row per point: every 24 bytes of data carry a row header, the activity id, a position and an index entry. */
@Tag("known-broken")
class RowRoutesTest extends RouteStorageContract {

    @Override
    String routes() {
        return "rows";
    }
}
