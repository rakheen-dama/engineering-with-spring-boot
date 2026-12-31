package com.engineeringwithspringboot.showcase.uber.matching.search;

import io.opentelemetry.context.Context;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * Finds a driver for each of a batch's riders. People in a crowd have the same nearest drivers, so each of them needs as many to
 * choose from as there are riders: whatever the others get, somebody is left. Drivers who can't be asked don't count, and more are
 * looked for instead.
 */
public class Pairs {

    private static final int MOST_DRIVERS = 1_000;                   // that location-service returns
    private static final int SEARCHES_AT_ONCE = 20;
    private static final int IDS_A_CALL = 400;

    /** Who is near a rider. */
    public interface Search {
        Found nearby(RideRequest ride, int radiusMetres, int limit);
    }

    private final Search location;
    private final Function<List<String>, Set<String>> taken;

    public Pairs(Search location, Function<List<String>, Set<String>> taken) {
        this.location = location;
        this.taken = taken;
    }

    /** For each rider the driver, or null. */
    public List<String> choose(List<Rider> riders, List<String> justChosen) {
        for (int limit = 2 * riders.size() + justChosen.size() + 10; ; limit *= 2) {
            int most = Math.min(MOST_DRIVERS, limit);
            var found = nearby(riders, most);
            var gone = taken(found.stream().flatMap(List::stream).map(Candidate::driverId).distinct().toList());
            gone.addAll(justChosen);
            var free = new ArrayList<List<Candidate>>();
            boolean enough = true;
            for (int i = 0; i < riders.size(); i++) {
                var passedOver = new HashSet<>(riders.get(i).passedOver());
                var candidates = found.get(i).stream().filter(c -> !gone.contains(c.driverId()) && !passedOver.contains(c.driverId()))
                        .limit(riders.size()).toList();
                free.add(candidates);
                enough &= candidates.size() == riders.size() || found.get(i).size() < most;
            }
            if (enough || most == MOST_DRIVERS) {
                return Pairing.choose(free);
            }
        }
    }

    private Set<String> taken(List<String> drivers) {
        var all = new HashSet<String>();
        for (int from = 0; from < drivers.size(); from += IDS_A_CALL) {
            all.addAll(taken.apply(drivers.subList(from, Math.min(from + IDS_A_CALL, drivers.size()))));
        }
        return all;
    }

    private List<List<Candidate>> nearby(Collection<Rider> riders, int limit) {
        var threads = Context.taskWrapping(Executors.newFixedThreadPool(SEARCHES_AT_ONCE, Thread.ofVirtual().factory()));      // in this trace
        try {
            var answers = riders.stream().map(rider -> threads.submit(
                    () -> location.nearby(rider.ride(), rider.radiusMetres(), limit).drivers())).toList();
            var found = new ArrayList<List<Candidate>>();
            for (var answer : answers) {
                found.add(answer.get());
            }
            return found;
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException why ? why : new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        } finally {
            threads.shutdownNow();                                   // one that failed ends the others
        }
    }
}
