package com.engineeringwithspringboot.uber.city;

/** A point on the map, and how far and which way to another. */
public record Place(double lat, double lng) {

    private static final double EARTH_RADIUS = 6_372_797.560856;       // the one Redis computes with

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

    /** {@code metres} nearer to the other place, or there. */
    public Place towards(Place other, double metres) {
        double all = metresTo(other);
        return all <= metres ? other
                : new Place(lat + (other.lat - lat) * metres / all, lng + (other.lng - lng) * metres / all);
    }
}
