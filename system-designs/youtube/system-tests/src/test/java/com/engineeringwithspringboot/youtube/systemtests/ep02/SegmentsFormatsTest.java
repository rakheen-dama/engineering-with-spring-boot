package com.engineeringwithspringboot.youtube.systemtests.ep02;

/** The ladder as HLS media playlists of 2 s MPEG-TS segments. */
class SegmentsFormatsTest extends PlayableFormatsContract {

    @Override
    protected String output() {
        return "segments";
    }
}
