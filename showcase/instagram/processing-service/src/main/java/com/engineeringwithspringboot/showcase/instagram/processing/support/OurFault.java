package com.engineeringwithspringboot.showcase.instagram.processing.support;

/**
 * Something on our side went wrong: no room on the disk, a file that is gone, a process that couldn't start or was ended by
 * somebody else. It says nothing about its sender's file, so it never refuses one: the work is tried again, like when storage is
 * away.
 */
public class OurFault extends RuntimeException {

    public OurFault(String message) {
        super(message, null, false, false);
    }
}
