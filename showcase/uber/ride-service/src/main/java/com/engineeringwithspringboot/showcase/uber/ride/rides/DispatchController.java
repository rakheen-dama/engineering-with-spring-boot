package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.people.Person;
import com.engineeringwithspringboot.showcase.uber.ride.support.Times;
import com.engineeringwithspringboot.showcase.uber.ride.web.Caller;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** For the dispatcher; that it is them, the gateway has checked. */
@RestController
class DispatchController {

    enum Outcome { OPEN, ACCEPTED, DECLINED, WITHDRAWN, EXPIRED }

    record SearchOffer(UUID offerId, String driverId, String driverName, Instant offeredAt, Instant expiresAt, Instant answeredAt,
                       @Schema(description = "WITHDRAWN: the rider cancelled, or the push failed") Outcome outcome, Integer metres,
                       String region) {
    }

    record Search(Ride ride, List<SearchOffer> offers) {
    }

    record Searches(List<Search> items, Instant serverTime) {
    }

    private record OfRide(UUID rideId, SearchOffer offer) {
    }

    private final JdbcClient db;
    private final RideViews views;

    DispatchController(JdbcClient db, RideViews views) {
        this.db = db;
        this.views = views;
    }

    @Operation(operationId = "searches", summary = "The latest searches, each with its offers in order")
    @ApiResponse(responseCode = "200", description = "The latest request first", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "403", description = "dispatchers-only, from the gateway")
    @GetMapping("/api/dispatch/rides")
    Searches searches(@Caller Person me, @RequestParam(defaultValue = "50") @Min(value = 1, message = "must be from 1 to 200")
                      @Max(value = 200, message = "must be from 1 to 200") int limit) {
        var rides = views.latest(limit);
        var offers = offers(rides.stream().map(Ride::rideId).toArray(UUID[]::new));
        return new Searches(rides.stream().map(ride -> new Search(ride, offers.stream().filter(o -> o.rideId().equals(ride.rideId()))
                .map(OfRide::offer).toList())).toList(), views.now());
    }

    private List<OfRide> offers(UUID[] rides) {
        return db.sql("""
                        SELECT o.id, o.ride_id, o.driver_id, driver.name, o.offered_at, o.expires_at, o.answered_at, o.metres, o.region,
                               COALESCE(o.outcome, CASE WHEN o.expires_at <= this_moment() THEN 'EXPIRED' ELSE 'OPEN' END) AS outcome
                        FROM offers o JOIN people driver ON driver.id = o.driver_id
                        WHERE o.ride_id = ANY(:rides::uuid[]) ORDER BY o.offered_at, o.id""").param("rides", rides)
                .query((row, n) -> new OfRide(row.getObject("ride_id", UUID.class), new SearchOffer(row.getObject("id", UUID.class),
                        row.getString("driver_id"), row.getString("name"), Times.read(row, "offered_at"), Times.read(row, "expires_at"),
                        Times.read(row, "answered_at"), Outcome.valueOf(row.getString("outcome")), row.getObject("metres", Integer.class),
                        row.getString("region")))).list();
    }
}
