package com.engineeringwithspringboot.youtube.systemtests.ep08;

/**
 * Viewers stream from the edge. Each viewer's URLs carry their own token (it names when it expires), and the edge
 * caches by object path, without the token: the first viewer's misses fill the cache, everyone after hits it.
 */
class CdnTest extends PlaybackOriginContract {

    @Override
    protected String playback() {
        return "cdn";
    }
}
