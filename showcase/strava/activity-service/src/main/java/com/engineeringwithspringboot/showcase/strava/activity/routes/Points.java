package com.engineeringwithspringboot.showcase.strava.activity.routes;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Where an athlete was, and when by the phone's clock, in milliseconds since 1970: columns of the same length. As columns of
 * plain numbers a route of 50,000 points takes 1.2 MB, as objects ten times that.
 */
@JsonDeserialize(using = PointsReader.class)
public record Points(
        @Schema(requiredMode = RequiredMode.REQUIRED) double[] lat,
        @Schema(requiredMode = RequiredMode.REQUIRED) double[] lon,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "milliseconds since 1970, each later than the one before") long[] at) {

    private static final double EARTH_RADIUS_M = 6_371_008.8;

    static Points ofSize(int size) {
        return new Points(new double[size], new double[size], new long[size]);
    }

    public int size() {
        return at.length;
    }

    /** Metres between two of them along a great circle (the haversine formula). Height is ignored. */
    public double metres(int from, int to) {
        double dLat = Math.toRadians(lat[to] - lat[from]);
        double dLon = Math.toRadians(lon[to] - lon[from]);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat[from])) * Math.cos(Math.toRadians(lat[to])) * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(a)));
    }
}
