package com.engineeringwithspringboot.youtube.systemtests.ep03;

/**
 * Adaptive bitrate: the multivariant playlist lists every rung with its peak bandwidth, every rung is cut at the same
 * points, and the player moves down the ladder as soon as a segment arrives slowly.
 */
class AdaptiveBitrateTest extends StreamingContract {

    @Override
    protected String output() {
        return "abr";
    }
}
