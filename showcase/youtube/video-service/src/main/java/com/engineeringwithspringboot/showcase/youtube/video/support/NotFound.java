package com.engineeringwithspringboot.showcase.youtube.video.support;

public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message, null, false, false);
    }
}
