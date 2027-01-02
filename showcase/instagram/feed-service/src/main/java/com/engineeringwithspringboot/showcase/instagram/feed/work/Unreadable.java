package com.engineeringwithspringboot.showcase.instagram.feed.work;

/** A message that no version of this service will be able to read: no JSON, or not its schema. */
final class Unreadable extends Exception {

    private final String reason;

    /** @param reason {@code not-json} or {@code not-the-schema} */
    Unreadable(String reason) {
        super(reason, null, false, false);
        this.reason = reason;
    }

    String reason() {
        return reason;
    }
}
