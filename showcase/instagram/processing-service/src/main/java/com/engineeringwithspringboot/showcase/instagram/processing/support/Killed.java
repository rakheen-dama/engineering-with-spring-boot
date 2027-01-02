package com.engineeringwithspringboot.showcase.instagram.processing.support;

/**
 * A process was killed, and not by us: memory ran out, whoever used it. Once it says nothing about the file; again and again,
 * for the same task, it does.
 */
public final class Killed extends OurFault {

    public Killed(String message) {
        super(message);
    }
}
