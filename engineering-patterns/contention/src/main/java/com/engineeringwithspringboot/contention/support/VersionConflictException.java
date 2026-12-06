package com.engineeringwithspringboot.contention.support;

/** An optimistic write matched zero rows: someone changed the row since we read it. */
public class VersionConflictException extends RuntimeException {

    public VersionConflictException(String message) {
        super(message);
    }
}
