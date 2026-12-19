package com.engineeringwithspringboot.strava.phone.recording;

import java.time.Instant;

/** What the phone's GPS reports. */
public record GpsPoint(double lat, double lon, Instant at) {

    private static final double EARTH_RADIUS_M = 6_371_008.8;

    /** Metres to another point along a great circle (the haversine formula). */
    public double metresTo(GpsPoint other) {
        double dLat = Math.toRadians(other.lat - lat);
        double dLon = Math.toRadians(other.lon - lon);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(other.lat)) * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.sqrt(a));
    }
}
