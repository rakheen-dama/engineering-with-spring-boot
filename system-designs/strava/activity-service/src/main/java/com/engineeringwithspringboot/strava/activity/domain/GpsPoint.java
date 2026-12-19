package com.engineeringwithspringboot.strava.activity.domain;

import java.time.Instant;

/** Where the athlete was, and when, by the phone's clock. */
public record GpsPoint(double lat, double lon, Instant at) {

    private static final double EARTH_RADIUS_M = 6_371_008.8;

    public GpsPoint {
        if (at == null || !(Math.abs(lat) <= 90) || !(Math.abs(lon) <= 180)) {
            throw new IllegalArgumentException("a point needs lat (-90..90), lon (-180..180) and at");
        }
    }

    /** Metres to another point along a great circle (the haversine formula). Height is ignored. */
    public double metresTo(GpsPoint other) {
        double dLat = Math.toRadians(other.lat - lat);
        double dLon = Math.toRadians(other.lon - lon);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(other.lat)) * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.sqrt(a));
    }
}
