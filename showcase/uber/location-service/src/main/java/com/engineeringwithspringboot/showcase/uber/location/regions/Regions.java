package com.engineeringwithspringboot.showcase.uber.location.regions;

import com.uber.h3core.H3Core;
import com.uber.h3core.LengthUnit;
import com.uber.h3core.util.LatLng;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The world cut into H3 cells, Uber's hexagonal grid. A region is one cell of about 250 km²: most searches stay inside one or
 * two, and a big city isn't a single one.
 */
@Component
public class Regions {

    private static final int RESOLUTION = 5;
    private static final double EARTH_RADIUS = 6_372_797.560856;       // the one Redis computes with

    private final H3Core h3;
    private final double edge;

    public Regions() {
        try {
            this.h3 = H3Core.newInstance();                            // unpacks its native library
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.edge = h3.getHexagonEdgeLengthAvg(RESOLUTION, LengthUnit.m);
    }

    public String of(Place at) {
        return h3.latLngToCellAddress(at.lat(), at.lng(), RESOLUTION);
    }

    /** The corners, in order. */
    public List<Place> border(String region) {
        return h3.cellToBoundary(region).stream().map(corner -> new Place(corner.lat, corner.lng)).toList();
    }

    /** Every region that a circle touches, the one it is centred in first. */
    public List<String> touching(Place centre, int radiusMetres) {
        var home = of(centre);
        // From a corner of the home cell, one ring of neighbours reaches about one edge further (less where the grid is squeezed,
        // hence 0.8). The rings hold more cells than needed; the distance decides.
        int rings = 1 + (int) (radiusMetres / (0.8 * edge));
        double reach = radiusMetres * 1.01 + 50;                       // the plane isn't the sphere
        return h3.gridDisk(home, rings).stream()
                .filter(cell -> cell.equals(home) || metresTo(cell, centre) <= reach)
                .sorted((a, b) -> Boolean.compare(b.equals(home), a.equals(home)))
                .toList();
    }

    /** From a place outside the cell to the nearest point of its border. */
    private double metresTo(String cell, Place from) {
        var border = h3.cellToBoundary(cell);
        double nearest = Double.MAX_VALUE;
        for (int i = 0; i < border.size(); i++) {
            nearest = Math.min(nearest, metresToSegment(border.get(i), border.get((i + 1) % border.size()), from));
        }
        return nearest;
    }

    private static double metresToSegment(LatLng a, LatLng b, Place from) {
        double ax = east(a, from);
        double ay = north(a, from);
        double dx = east(b, from) - ax;
        double dy = north(b, from) - ay;
        double t = Math.clamp(-(ax * dx + ay * dy) / (dx * dx + dy * dy), 0, 1);
        return Math.hypot(ax + t * dx, ay + t * dy);
    }

    private static double north(LatLng point, Place from) {
        return Math.toRadians(point.lat - from.lat()) * EARTH_RADIUS;
    }

    private static double east(LatLng point, Place from) {
        double degrees = Math.IEEEremainder(point.lng - from.lng(), 360);      // the short way round
        return Math.toRadians(degrees) * Math.cos(Math.toRadians(from.lat())) * EARTH_RADIUS;
    }
}
