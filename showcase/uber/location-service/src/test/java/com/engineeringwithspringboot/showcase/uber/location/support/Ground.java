package com.engineeringwithspringboot.showcase.uber.location.support;

import com.engineeringwithspringboot.showcase.uber.location.regions.Place;

/** Metres on the sphere that Redis computes with. */
public final class Ground {

    private static final double RADIUS = 6_372_797.560856;

    private Ground() {
    }

    public static Place from(Place start, double eastMetres, double northMetres) {
        return new Place(start.lat() + Math.toDegrees(northMetres / RADIUS),
                start.lng() + Math.toDegrees(eastMetres / RADIUS / Math.cos(Math.toRadians(start.lat()))));
    }

    public static double metres(Place a, Place b) {
        double lat = Math.sin(Math.toRadians(b.lat() - a.lat()) / 2);
        double lng = Math.sin(Math.toRadians(b.lng() - a.lng()) / 2);
        return 2 * RADIUS * Math.asin(Math.sqrt(lat * lat + Math.cos(Math.toRadians(a.lat())) * Math.cos(Math.toRadians(b.lat())) * lng * lng));
    }
}
