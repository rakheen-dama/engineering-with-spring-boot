package com.engineeringwithspringboot.uber.systemtests.support;

import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** What ride-service wrote down about offers and rides: who was asked, from when until when, by the database's clock. */
public final class Offers {

    public record Offer(UUID offerId, UUID rideId, String driverId, Instant from, Instant until, String outcome) {
    }

    private final SystemUnderTest system;

    Offers(SystemUnderTest system) {
        this.system = system;
    }

    /** All offers, oldest first. One ends with its answer or with its window, whichever comes first. */
    public List<Offer> all() {
        try (var connection = system.rides(); var statement = connection.createStatement();
             var rows = statement.executeQuery("""
                     SELECT id, ride_id, driver_id, offered_at, least(answered_at, expires_at), outcome
                     FROM offers ORDER BY offered_at""")) {
            var offers = new ArrayList<Offer>();
            while (rows.next()) {
                offers.add(new Offer(rows.getObject(1, UUID.class), rows.getObject(2, UUID.class), rows.getString(3),
                        rows.getObject(4, OffsetDateTime.class).toInstant(),
                        rows.getObject(5, OffsetDateTime.class).toInstant(), rows.getString(6)));
            }
            return offers;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public List<Offer> of(UUID rideId) {
        return all().stream().filter(o -> o.rideId().equals(rideId)).toList();
    }

    /** Pairs of offers that were open at the same time, for the same driver or for the same ride. */
    public List<String> overlapping(Function<Offer, Object> by) {
        var overlaps = new ArrayList<String>();
        all().stream().collect(Collectors.groupingBy(by)).forEach((key, offers) -> {
            for (int i = 0; i < offers.size(); i++) {
                for (int j = i + 1; j < offers.size(); j++) {
                    if (offers.get(j).from().isBefore(offers.get(i).until())) {
                        overlaps.add(key + ": " + offers.get(i) + " and " + offers.get(j));
                    }
                }
            }
        });
        return overlaps;
    }

    /** A number from the rides database. */
    public long count(String sql) {
        try (var connection = system.rides(); var statement = connection.createStatement();
             var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
