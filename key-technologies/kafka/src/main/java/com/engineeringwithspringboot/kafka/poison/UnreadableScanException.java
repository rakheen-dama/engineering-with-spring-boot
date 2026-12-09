package com.engineeringwithspringboot.kafka.poison;

/** The record is not a scan at all. Retrying cannot help: it fails the same way every time. */
public class UnreadableScanException extends RuntimeException {

    public UnreadableScanException(String value, Throwable cause) {
        super("not a scan: " + (value == null ? "null (a tombstone)"
                : value.length() > 40 ? value.substring(0, 40) + "..." : value), cause);
    }
}
