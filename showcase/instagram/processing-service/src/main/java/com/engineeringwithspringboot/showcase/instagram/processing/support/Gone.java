package com.engineeringwithspringboot.showcase.instagram.processing.support;

/** A file that should be in storage isn't. Storage itself is well. */
public final class Gone extends OurFault {

    public Gone() {
        super("a file isn't in storage any more");
    }
}
