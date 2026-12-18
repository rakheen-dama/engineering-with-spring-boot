package com.engineeringwithspringboot.showcase.scalingreads.app.support;

/** Too many people at once: the request was turned away before it did anything. Trying again in a moment is fine. */
public class Busy extends RuntimeException {

    public Busy(String reason) {
        super(reason, null, false, false);
    }
}
