package com.engineeringwithspringboot.uber.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/** ❌ A search reads everybody at the rider's latitude; every ping goes to the log. */
@Tag("known-broken")
class TableTest extends NearbyContract {

    @Override
    String store() {
        return "table";
    }
}
