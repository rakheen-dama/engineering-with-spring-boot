package com.engineeringwithspringboot.youtube.systemtests.ep02;

/** The ladder as HLS, with a multivariant playlist over it (the baseline's output). */
class AbrFormatsTest extends PlayableFormatsContract {

    @Override
    protected String output() {
        return "abr";
    }
}
