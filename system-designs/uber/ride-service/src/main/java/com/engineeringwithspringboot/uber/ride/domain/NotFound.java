package com.engineeringwithspringboot.uber.ride.domain;

/** No such thing, or not yours: the answer doesn't say which. */
public class NotFound extends RuntimeException {

    public NotFound(String what) {
        super("no such " + what);
    }
}
