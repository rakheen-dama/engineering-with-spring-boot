package com.engineeringwithspringboot.uber.matching.step;

import com.engineeringwithspringboot.uber.matching.MatchingProperties.Rules;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * One ride's search so far: who has been asked (never again), who was busy when we tried (passed over until
 * nobody else is left), and
 * how far to look. Pure state, so a workflow can hold it.
 */
public class Hunt {

    private final Rules rules;
    private final Set<String> asked = new LinkedHashSet<>();
    private final Set<String> busy = new LinkedHashSet<>();
    private int radius;

    public Hunt(Rules rules) {
        this(rules, List.of(), rules.radiusMetres());
    }

    public Hunt(Rules rules, Collection<String> asked, int radius) {
        this.rules = rules;
        this.asked.addAll(asked);
        this.radius = radius;
    }

    public int radius() {
        return radius;
    }

    /** Enough that new faces are left once the known ones are taken out. */
    public int limit() {
        return Math.min(1_000, rules.candidates() + asked.size() + busy.size());
    }

    public List<Candidate> fresh(List<Candidate> found) {
        return found.stream().filter(c -> !asked.contains(c.driverId()) && !busy.contains(c.driverId()))
                .limit(rules.candidates()).toList();
    }

    /** Whom a batch must not choose for this ride. */
    public List<String> passedOver() {
        return Stream.concat(asked.stream(), busy.stream()).toList();
    }

    public void asked(String driverId) {
        asked.add(driverId);
    }

    public void busy(String driverId) {
        busy.add(driverId);
    }

    /** Nobody new is there: look further, and at the busy ones again, who may be free by now. */
    public void nobody() {
        busy.clear();
        radius = Math.min(radius * 2, Math.max(rules.radiusMetres(), rules.maxRadiusMetres()));
    }
}
