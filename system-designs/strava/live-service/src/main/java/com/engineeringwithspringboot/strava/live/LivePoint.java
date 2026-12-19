package com.engineeringwithspringboot.strava.live;

import java.time.Instant;

/** A point of an activity in progress. {@code seq}: its place in the recording. */
public record LivePoint(int seq, double lat, double lon, Instant at) {

    public LivePoint {
        if (seq < 0 || at == null || !(Math.abs(lat) <= 90) || !(Math.abs(lon) <= 180)) {
            throw new IllegalArgumentException("a point needs seq, lat (-90..90), lon (-180..180) and at");
        }
    }

    String member() {
        return seq + "|" + lat + "|" + lon + "|" + at;
    }

    static LivePoint of(String member) {
        var parts = member.split("\\|");
        return new LivePoint(Integer.parseInt(parts[0]), Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                Instant.parse(parts[3]));
    }
}
