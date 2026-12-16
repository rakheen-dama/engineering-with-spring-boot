package com.engineeringwithspringboot.newsaggregator.feed.read;

/** A reader's request this service can't serve as asked (a bad limit or cursor): answered 400. */
public class BadRequest extends RuntimeException {

    public BadRequest(String message) {
        super(message);
    }
}
