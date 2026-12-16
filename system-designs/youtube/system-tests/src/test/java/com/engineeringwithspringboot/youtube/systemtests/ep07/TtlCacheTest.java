package com.engineeringwithspringboot.youtube.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/** ❌ Cached for 60 s and left alone when the video changes: a view during processing keeps it "processing". */
@Tag("known-broken")
class TtlCacheTest extends MetadataCacheContract {

    @Override
    protected String cache() {
        return "ttl";
    }
}
