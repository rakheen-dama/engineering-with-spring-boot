package com.engineeringwithspringboot.youtube.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/** ❌ Every view reads Postgres: always fresh, and a hot video's every view is a query. */
@Tag("known-broken")
class NoCacheTest extends MetadataCacheContract {

    @Override
    protected String cache() {
        return "none";
    }
}
