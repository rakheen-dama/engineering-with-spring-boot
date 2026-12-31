package com.engineeringwithspringboot.showcase.uber.ride.fares;

import com.engineeringwithspringboot.showcase.uber.ride.fares.Maps.Route;
import com.engineeringwithspringboot.showcase.uber.ride.support.Times;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Prices: a base, a rate per kilometre and one per minute. Every estimate is a row of its own. */
@Component
public class Fares {

    public static final String CURRENCY = "USD";

    private final JdbcClient db;
    private final Maps maps;

    Fares(JdbcClient db, Maps maps) {
        this.db = db;
        this.maps = maps;
    }

    Fare estimate(String riderId, Place pickup, Place destination) {
        var route = maps.route(pickup, destination);
        int cents = cents(route);
        var id = UUID.randomUUID();
        return db.sql("""
                        INSERT INTO fares (id, rider_id, pickup_lat, pickup_lng, dest_lat, dest_lng, metres, seconds, cents, expires_at)
                        VALUES (:id, :rider, :pickupLat, :pickupLng, :destLat, :destLng, :metres, :seconds, :cents,
                                this_moment() + interval '10 minutes')
                        RETURNING expires_at, this_moment() AS now""")
                .param("id", id).param("rider", riderId)
                .param("pickupLat", pickup.lat()).param("pickupLng", pickup.lng())
                .param("destLat", destination.lat()).param("destLng", destination.lng())
                .param("metres", route.metres()).param("seconds", route.seconds()).param("cents", cents)
                .query((row, n) -> new Fare(id, pickup, destination, route.metres(), route.seconds(), cents, CURRENCY,
                        Times.read(row, "expires_at"),
                        Times.read(row, "now"))).single();
    }

    /** Whole cents, each part cut. */
    static int cents(Route route) {
        return Math.toIntExact(200 + route.metres() * 90L / 1000 + route.seconds() * 20L / 60);
    }
}
