package com.engineeringwithspringboot.youtube.systemtests.ep02;

/** One whole H.264 + AAC MP4 per rung of the ladder: the TV takes the 360p one, the phone the 144p one. */
class RenditionsFormatsTest extends PlayableFormatsContract {

    @Override
    protected String output() {
        return "renditions";
    }
}
