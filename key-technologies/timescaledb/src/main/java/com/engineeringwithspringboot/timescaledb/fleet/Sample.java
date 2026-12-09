package com.engineeringwithspringboot.timescaledb.fleet;

import java.time.OffsetDateTime;

/** One point of the {@code cpu} measurement: when, which host (the tag), and the value (the field). */
public record Sample(OffsetDateTime time, String host, double usage) {
}
