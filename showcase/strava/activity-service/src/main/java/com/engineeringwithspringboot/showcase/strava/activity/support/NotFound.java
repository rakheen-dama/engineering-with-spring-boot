package com.engineeringwithspringboot.showcase.strava.activity.support;

/** There is no such thing, or it isn't the caller's to see: the answer doesn't tell which. */
public class NotFound extends Refused {

    public NotFound() {
        super(Code.NOT_FOUND);
    }
}
