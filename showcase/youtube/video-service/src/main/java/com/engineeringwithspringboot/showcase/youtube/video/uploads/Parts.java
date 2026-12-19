package com.engineeringwithspringboot.showcase.youtube.video.uploads;

/** How a file is cut for uploading: parts of 5 MiB (S3's smallest), numbered from 1; only the last may be smaller. */
public final class Parts {

    public static final long BYTES = 5 * 1024 * 1024;

    private Parts() {
    }

    public static int count(long sizeBytes) {
        return Math.toIntExact(Math.ceilDiv(sizeBytes, BYTES));
    }

    static long size(long sizeBytes, int part) {
        return part < count(sizeBytes) ? BYTES : sizeBytes - BYTES * (part - 1);
    }
}
