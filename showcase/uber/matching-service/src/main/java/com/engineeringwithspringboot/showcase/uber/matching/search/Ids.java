package com.engineeringwithspringboot.showcase.uber.matching.search;

import java.util.UUID;

/** The workflows' ids: one search per ride, one open batch per region. */
public final class Ids {

    private Ids() {
    }

    public static String search(UUID rideId) {
        return "ride-" + rideId;
    }

    public static String batch(String region) {
        return "batch-" + region;
    }
}
