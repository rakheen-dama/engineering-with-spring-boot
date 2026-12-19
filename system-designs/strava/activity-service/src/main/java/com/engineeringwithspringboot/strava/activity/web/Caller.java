package com.engineeringwithspringboot.strava.activity.web;

/**
 * Who is asking: {@code X-Athlete-Id}, trusted as it is (authentication is outside this design's scope, as in the
 * source; with it, the gateway would set the header from the session and drop any the client sent). What that athlete
 * may do is checked all the same: everybody writes only what is their own.
 */
final class Caller {

    static final String HEADER = "X-Athlete-Id";

    static final class ForbiddenException extends RuntimeException {

        ForbiddenException(String message) {
            super(message);
        }
    }

    private Caller() {
    }

    static void requireSelf(String caller, String athleteId) {
        if (!caller.equals(athleteId)) {
            throw new ForbiddenException("only " + athleteId + " may do this");
        }
    }
}
