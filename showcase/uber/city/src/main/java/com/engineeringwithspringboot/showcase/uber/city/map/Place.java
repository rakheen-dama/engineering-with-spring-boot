package com.engineeringwithspringboot.showcase.uber.city.map;

import java.util.random.RandomGenerator;

/** A point on the map. Distances are great circles on the globe that Redis computes with (contracts/phone.md, "Pings"). */
public record Place(double lat, double lng) {

    private static final double EARTH_RADIUS = 6_372_797.560856;

    public double metresTo(Place other) {
        double dLat = Math.toRadians(other.lat - lat);
        double dLng = Math.toRadians(other.lng - lng);
        double h = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(other.lat)) * Math.pow(Math.sin(dLng / 2), 2);
        return 2 * EARTH_RADIUS * Math.asin(Math.sqrt(h));
    }

    /** So many metres north and east of here. */
    public Place plus(double north, double east) {
        return new Place(lat + Math.toDegrees(north / EARTH_RADIUS),
                lng + Math.toDegrees(east / EARTH_RADIUS / Math.cos(Math.toRadians(lat))));
    }

    /** So many metres nearer to the other place, or there. */
    public Place towards(Place other, double metres) {
        double all = metresTo(other);
        return all <= metres ? other
                : new Place(lat + (other.lat - lat) * metres / all, lng + (other.lng - lng) * metres / all);
    }

    /** Somewhere that is at least {@code from} and at most {@code to} metres from here, anywhere in that ring alike. */
    public Place somewhere(double from, double to, RandomGenerator random) {
        double metres = Math.sqrt(from * from + random.nextDouble() * (to * to - from * from));
        double direction = random.nextDouble(2 * Math.PI);
        return plus(metres * Math.cos(direction), metres * Math.sin(direction));
    }
}
