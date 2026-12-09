package com.engineeringwithspringboot.timescaledb.rollup;

import java.time.OffsetDateTime;

/** One point of a chart: a host's average usage over one bucket. */
public record Point(OffsetDateTime bucket, String host, double usage) {
}
