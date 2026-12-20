package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.routes.Points;

/** At most 64 places of the route, evenly picked by their number, always with the first and the last (contracts/recording.md). */
record Outline(double[] lat, double[] lon) {

    static final Outline NONE = new Outline(new double[0], new double[0]);
    private static final int MOST = 64;

    static Outline of(Points points) {
        int n = points.size();
        int picked = Math.min(n, MOST);
        var lat = new double[picked];
        var lon = new double[picked];
        for (int i = 0; i < picked; i++) {
            int from = n <= MOST ? i : i * (n - 1) / (MOST - 1);
            lat[i] = points.lat()[from];
            lon[i] = points.lon()[from];
        }
        return new Outline(lat, lon);
    }
}
