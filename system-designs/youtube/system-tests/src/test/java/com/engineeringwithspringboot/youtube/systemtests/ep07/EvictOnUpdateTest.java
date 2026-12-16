package com.engineeringwithspringboot.youtube.systemtests.ep07;

/** Cached, and every committed change to the video deletes its entry: the next view reads the new row. */
class EvictOnUpdateTest extends MetadataCacheContract {

    @Override
    protected String cache() {
        return "evict-on-update";
    }
}
