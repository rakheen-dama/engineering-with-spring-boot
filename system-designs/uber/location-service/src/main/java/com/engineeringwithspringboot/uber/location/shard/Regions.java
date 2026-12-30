package com.engineeringwithspringboot.uber.location.shard;

import com.engineeringwithspringboot.uber.location.LocationProperties;
import com.uber.h3core.H3Core;
import com.uber.h3core.LengthUnit;
import com.uber.h3core.util.LatLng;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The world cut into H3 cells, Uber's hexagonal grid. A region is one cell. Its size is chosen against the search
 * radius: most searches should stay inside one, and a big city shouldn't be a single one.
 */
@Component
public class Regions {

    private static final double EARTH_RADIUS = 6_372_797.560856;       // the one Redis computes with

    private final H3Core h3;
    private final int resolution;
    private final double edge;

    @Autowired
    Regions(LocationProperties properties) {
        this(properties.regionResolution());
    }

    public Regions(int resolution) {
        try {
            this.h3 = H3Core.newInstance();                             // unpacks its native library
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.resolution = resolution;
        this.edge = h3.getHexagonEdgeLengthAvg(resolution, LengthUnit.m);
    }

    public String of(double lat, double lng) {
        return h3.latLngToCellAddress(lat, lng, resolution);
    }

    /** Every region that a circle touches, the one it is centred in first. */
    List<String> touching(double lat, double lng, int radiusMetres) {
        var home = of(lat, lng);
        // From a corner of the home cell, one ring of neighbours reaches about one edge further (less where the grid
        // is squeezed, hence 0.8). The rings hold more cells than needed; the distance below decides.
        int rings = 1 + (int) (radiusMetres / (0.8 * edge));
        double reach = radiusMetres * 1.01 + 50;                        // the plane isn't the sphere
        return h3.gridDisk(home, rings).stream()
                .filter(cell -> cell.equals(home) || metresTo(cell, lat, lng) <= reach)
                .sorted((a, b) -> Boolean.compare(b.equals(home), a.equals(home)))
                .toList();
    }

    /** From a place outside the cell to the nearest point of its border. */
    private double metresTo(String cell, double lat, double lng) {
        var border = h3.cellToBoundary(cell);
        double nearest = Double.MAX_VALUE;
        for (int i = 0; i < border.size(); i++) {
            nearest = Math.min(nearest, metresToSegment(border.get(i), border.get((i + 1) % border.size()), lat, lng));
        }
        return nearest;
    }

    private static double metresToSegment(LatLng a, LatLng b, double lat, double lng) {
        double ax = east(a, lat, lng);
        double ay = Math.toRadians(a.lat - lat) * EARTH_RADIUS;
        double dx = east(b, lat, lng) - ax;
        double dy = Math.toRadians(b.lat - lat) * EARTH_RADIUS - ay;
        double t = Math.clamp(-(ax * dx + ay * dy) / (dx * dx + dy * dy), 0, 1);
        return Math.hypot(ax + t * dx, ay + t * dy);
    }

    private static double east(LatLng point, double lat, double lng) {
        double degrees = Math.IEEEremainder(point.lng - lng, 360);      // the short way round
        return Math.toRadians(degrees) * Math.cos(Math.toRadians(lat)) * EARTH_RADIUS;
    }
}
