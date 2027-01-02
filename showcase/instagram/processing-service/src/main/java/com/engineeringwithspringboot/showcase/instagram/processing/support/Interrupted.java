package com.engineeringwithspringboot.showcase.instagram.processing.support;

/** The work was interrupted: the task was called off, or this instance is stopping. Whatever it had started is over. */
public class Interrupted extends RuntimeException {

    public Interrupted() {
        super("interrupted", null, false, false);
    }
}
