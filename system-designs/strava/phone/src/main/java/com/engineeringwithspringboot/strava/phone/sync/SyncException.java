package com.engineeringwithspringboot.strava.phone.sync;

/** A request that got no good answer. The phone can't know whether the server did what it asked. */
public class SyncException extends RuntimeException {

    public SyncException(String message, Throwable cause) {
        super(message, cause);
    }
}
