package com.engineeringwithspringboot.strava.systemtests.ep08b;

/** Ten seconds behind, where the points on both sides have arrived and the way between them can be drawn. */
class BufferedPlaybackTest extends PlaybackContract {

    @Override
    String playback() {
        return "buffered";
    }
}
