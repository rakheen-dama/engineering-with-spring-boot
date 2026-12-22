package com.engineeringwithspringboot.showcase.strava.companions.recording;

/** A position, in degrees, and when the phone was there: milliseconds since 1970. */
public record Point(double lat, double lon, long at) {

    private static final double EARTH_RADIUS_M = 6_371_008.8;

    public Point {
        if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) {
            throw new IllegalArgumentException("not a position");
        }
    }

    /** Metres to another point along a great circle (the haversine formula). */
    double metresTo(Point other) {
        double dLat = Math.toRadians(other.lat - lat);
        double dLon = Math.toRadians(other.lon - lon);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(other.lat)) * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.sqrt(a));
    }
}
