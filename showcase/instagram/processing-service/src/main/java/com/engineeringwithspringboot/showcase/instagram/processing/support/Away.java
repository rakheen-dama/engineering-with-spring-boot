package com.engineeringwithspringboot.showcase.instagram.processing.support;

/** Something this service needs didn't answer, or not with what was asked for. It is asked again, for a day if need be. */
public class Away extends RuntimeException {

    private final String what;

    /** @param what {@code storage} or {@code post-service} */
    public Away(String what) {
        super(what + " isn't answering", null, false, false);
        this.what = what;
    }

    public String what() {
        return what;
    }
}
