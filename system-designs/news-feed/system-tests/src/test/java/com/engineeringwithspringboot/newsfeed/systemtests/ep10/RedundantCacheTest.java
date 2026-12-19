package com.engineeringwithspringboot.newsfeed.systemtests.ep10;

/** Any node may have it, each read asks one at random. */
class RedundantCacheTest extends ViralPostContract {

    @Override
    String cache() {
        return "redundant";
    }
}
