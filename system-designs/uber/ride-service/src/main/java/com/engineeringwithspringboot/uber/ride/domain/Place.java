package com.engineeringwithspringboot.uber.ride.domain;

/** A point on the map. The latitudes are the ones Redis can index (GEOADD). */
public record Place(double lat, double lng) {

    public Place {
        if (!(Math.abs(lat) <= 85.05112878) || !(Math.abs(lng) <= 180)) {
            throw new IllegalArgumentException("not a place we serve");
        }
    }
}
