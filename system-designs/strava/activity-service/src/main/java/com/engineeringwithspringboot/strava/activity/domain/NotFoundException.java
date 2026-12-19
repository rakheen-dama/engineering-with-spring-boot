package com.engineeringwithspringboot.strava.activity.domain;

/** No such athlete or activity, or none the caller may see. */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
