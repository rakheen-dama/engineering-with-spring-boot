package com.engineeringwithspringboot.showcase.uber.matching.search;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What a search remembers: who was asked (never again for this ride), who was busy (passed over until nobody else is left), and how
 * far to look. Pure state, so a workflow can hold it.
 */
class Hunt {

    private static final int MOST = 1_000;                            // that location-service returns

    private final Rules rules;
    private final Set<String> asked = new LinkedHashSet<>();
    private final Set<String> busy = new LinkedHashSet<>();
    private int radius;

    Hunt(Rules rules) {
        this.rules = rules;
        this.radius = rules.radiusMetres();
    }

    int radius() {
        return radius;
    }

    /** Enough that new faces are left once the known ones are taken out. */
    int limit() {
        return Math.min(MOST, rules.candidates() + asked.size() + busy.size());
    }

    /** The nearest who are neither asked nor busy. */
    List<String> fresh(Found found) {
        return found.drivers().stream().map(Candidate::driverId).filter(driver -> !asked.contains(driver) && !busy.contains(driver))
                .limit(rules.candidates()).toList();
    }

    List<String> passedOver() {
        return Stream.concat(asked.stream(), busy.stream()).toList();
    }

    void asked(String driver) {
        asked.add(driver);
    }

    void busy(String driver) {
        busy.add(driver);
    }

    /** Nobody new is there: look further, and at the busy ones again, who may be free by now. */
    void nobody() {
        busy.clear();
        radius = Math.min(radius * 2, rules.maxRadiusMetres());
    }
}
