package com.engineeringwithspringboot.uber.ride.domain;

import com.engineeringwithspringboot.uber.ride.RideProperties;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Estimates. Pricing is a stand-in: a base, a rate per kilometre and one per minute. */
@Service
public class Fares {

    private final JdbcClient db;
    private final Maps maps;
    private final RideProperties properties;

    Fares(JdbcClient db, Maps maps, RideProperties properties) {
        this.db = db;
        this.maps = maps;
        this.properties = properties;
    }

    public Fare estimate(String riderId, Place pickup, Place destination) {
        var route = maps.route(pickup, destination);
        int cents = Math.toIntExact(200 + route.metres() * 90L / 1000 + route.seconds() * 20L / 60);
        var id = UUID.randomUUID();
        var expiresAt = db.sql("""
                        INSERT INTO fares (id, rider_id, pickup_lat, pickup_lng, dest_lat, dest_lng, metres, seconds,
                                           cents, expires_at)
                        VALUES (:id, :rider, :pickupLat, :pickupLng, :destLat, :destLng, :metres, :seconds, :cents,
                                clock_timestamp() + :valid * interval '1 millisecond')
                        RETURNING expires_at""")
                .param("id", id).param("rider", riderId)
                .param("pickupLat", pickup.lat()).param("pickupLng", pickup.lng())
                .param("destLat", destination.lat()).param("destLng", destination.lng())
                .param("metres", route.metres()).param("seconds", route.seconds()).param("cents", cents)
                .param("valid", properties.fareValid().toMillis())
                .query(OffsetDateTime.class).single();
        return new Fare(id, pickup, destination, route.metres(), route.seconds(), cents, expiresAt);
    }
}
