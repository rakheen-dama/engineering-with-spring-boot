package com.engineeringwithspringboot.youtube.systemtests.ep09;

/**
 * Reports are ordered by (session, seq): the session is issued by the server when a viewing starts (a later viewing,
 * on any device, has a higher one), the sequence by the player. A Lua script applies a report only if it comes later.
 */
class SessionSequenceTest extends ProgressOrderContract {

    @Override
    protected String order() {
        return "session-sequence";
    }
}
