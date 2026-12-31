package com.engineeringwithspringboot.showcase.uber.city.phone;

import com.engineeringwithspringboot.showcase.uber.city.map.Place;
import java.util.random.RandomGenerator;

/** How a simulated driver moves, at 8 m/s: from corner to corner of their part of town with rests of up to 90 s, or on an errand. */
final class Wheels {

    private static final double METRES_PER_SECOND = 8;
    private static final double LONGEST_REST = 90;

    private final Place centre;
    private final double radius;
    private final RandomGenerator random;

    private Place here;
    private Place errand;
    private Place corner;
    private double rest;

    Wheels(Place centre, double radius, RandomGenerator random) {
        this.centre = centre;
        this.radius = radius;
        this.random = random;
        this.here = somewhere();
    }

    synchronized Place here() {
        return here;
    }

    /** From now on straight to this place, and there they wait. Null: back to their part of town. */
    synchronized void errand(Place to) {
        errand = to;
        corner = null;
        rest = 0;
    }

    synchronized Place move(long seconds) {
        if (errand != null) {
            here = here.towards(errand, METRES_PER_SECOND * seconds);
        } else if (rest > 0) {
            rest -= seconds;
        } else {
            if (corner == null) {
                corner = somewhere();
            }
            here = here.towards(corner, METRES_PER_SECOND * seconds);
            if (here.equals(corner)) {
                corner = null;
                rest = random.nextDouble(LONGEST_REST);
            }
        }
        return here;
    }

    private Place somewhere() {
        return centre.somewhere(0, radius, random);
    }
}
