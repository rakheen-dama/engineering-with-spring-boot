package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.time.Duration;

/** What one process may use: wall-clock time, CPU time, and bytes in any file it writes. Memory is the same for all. */
record Limits(Duration time, Duration cpu, long fileBytes) {

    static final long MB = 1_000_000;
}
