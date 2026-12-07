package com.engineeringwithspringboot.scalingwrites.engagement;

/** The system is too far behind to take this write. The client should retry later (HTTP 429). */
public class OverloadedException extends RuntimeException {

    public OverloadedException(String message) {
        super(message);
    }
}
