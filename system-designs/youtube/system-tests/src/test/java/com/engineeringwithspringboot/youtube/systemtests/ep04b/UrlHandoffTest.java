package com.engineeringwithspringboot.youtube.systemtests.ep04b;

/** Segments stay in object storage; activities pass keys (a few dozen bytes each). */
class UrlHandoffTest extends HandoffContract {

    @Override
    protected String handoff() {
        return "urls";
    }
}
