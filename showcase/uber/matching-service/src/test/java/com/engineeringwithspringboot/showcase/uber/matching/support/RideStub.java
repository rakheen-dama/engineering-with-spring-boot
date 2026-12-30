package com.engineeringwithspringboot.showcase.uber.matching.support;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** ride-service's rules about offers (contracts/rides.md), in memory: one lock is its database. */
public final class RideStub extends Stub {

    private static final Duration AT_LEAST = Duration.ofSeconds(5);
    private static final Duration REST = Duration.ofMinutes(2);

    /** What a change tells the others. */
    interface Events {
        void update(String type, UUID rideId, UUID offerId, String driverId);
    }

    /** An offer as it is in the table. */
    public record Offer(UUID offerId, UUID rideId, String driverId, Instant offeredAt, Instant expiresAt, Instant answeredAt, String outcome,
                        JsonNode search) {

        Offer answered(String how) {
            return new Offer(offerId, rideId, driverId, offeredAt, expiresAt, Instant.now(), how, search);
        }

        /** The moment from which another one may be made. */
        public Instant end() {
            return answeredAt != null && answeredAt.isBefore(expiresAt) ? answeredAt : expiresAt;
        }
    }

    private static final class Ride {
        private final Instant matchBy;
        private String status = "MATCHING";
        private String driver;

        private Ride(Instant matchBy) {
            this.matchBy = matchBy;
        }
    }

    private static final class Driver {
        private UUID offer;
        private Instant until;
        private UUID ride;
    }

    private final Map<UUID, Ride> rides = new HashMap<>();
    private final Map<UUID, Offer> offers = new LinkedHashMap<>();
    private final Map<String, Driver> drivers = new HashMap<>();
    private final Events events;
    private volatile Duration window = Duration.ofSeconds(10);
    private volatile int failing;

    RideStub(Events events) {
        super(World.TOKEN_RIDE);
        this.events = events;
    }

    /** How long an offer lasts at most, from now on. */
    public void window(Duration atMost) {
        window = atMost;
    }

    /** Every call gets this status, until it is 0 again. */
    public void failing(int status) {
        failing = status;
    }

    public synchronized void requested(UUID rideId, Instant matchBy) {
        rides.put(rideId, new Ride(matchBy));
    }

    @Override
    synchronized Reply answer(Call call) {
        if (failing != 0) {
            return Reply.problem(failing, "test");
        }
        if (call.path().equals("/internal/drivers/taken")) {
            var ids = call.body().required("driverIds").valueStream().map(JsonNode::asString).toList();
            return ids.size() > 400 ? Reply.problem(400, "invalid-request") : new Reply(200, Map.of("taken", ids.stream().filter(this::taken).toList()));
        }
        var parts = call.path().split("/");
        var rideId = UUID.fromString(parts[3]);
        var ride = rides.get(rideId);
        if (ride == null) {
            return Reply.problem(404, "not-found");
        }
        if (call.path().endsWith("/give-up")) {
            if (ride.status.equals("MATCHING") && !Instant.now().isBefore(ride.matchBy)) {
                ride.status = "NO_DRIVERS";
                events.update("NO_DRIVERS", rideId, null, null);
            }
            return new Reply(204, null);
        }
        var offerId = UUID.fromString(parts[5]);
        return call.path().endsWith("/withdraw") ? withdraw(offerId) : offer(rideId, ride, offerId, call.body());
    }

    private Reply offer(UUID rideId, Ride ride, UUID offerId, JsonNode body) {
        if (offers.containsKey(offerId)) {
            return state(offers.get(offerId));
        }
        var now = Instant.now();
        var left = Duration.between(now, ride.matchBy);
        if (!ride.status.equals("MATCHING")) {
            return Reply.problem(409, "ride-closed");
        }
        if (offers.values().stream().anyMatch(o -> o.rideId().equals(rideId) && o.outcome() == null && o.expiresAt().isAfter(now))) {
            return Reply.problem(409, "offer-open");
        }
        if (left.compareTo(AT_LEAST) < 0) {
            return Reply.problem(409, "too-late");
        }
        var name = body.required("driverId").asString();
        if (taken(name)) {
            return Reply.problem(409, "driver-busy");
        }
        var driver = drivers.computeIfAbsent(name, d -> new Driver());
        driver.offer = offerId;
        driver.until = now.plus(left.compareTo(window) < 0 ? left : window);
        offers.put(offerId, new Offer(offerId, rideId, name, now, driver.until, null, null, body.path("search")));
        return state(offers.get(offerId));
    }

    private boolean taken(String name) {
        var driver = drivers.get(name);
        return driver != null && (driver.ride != null || driver.until != null && driver.until.plus(REST).isAfter(Instant.now()));
    }

    private Reply withdraw(UUID offerId) {
        var offer = offers.get(offerId);
        if (offer == null) {
            return Reply.problem(404, "not-found");
        }
        if (offer.outcome() == null) {
            offers.put(offerId, offer.answered("WITHDRAWN"));
            release(offer);
        }
        return state(offers.get(offerId));
    }

    private static Reply state(Offer offer) {
        var state = JSON.createObjectNode().put("offerId", offer.offerId().toString()).put("rideId", offer.rideId().toString())
                .put("driverId", offer.driverId()).put("offeredAt", offer.offeredAt().toString()).put("expiresAt", offer.expiresAt().toString())
                .put("outcome", offer.outcome()).put("over", !offer.expiresAt().isAfter(Instant.now())).put("addedLater", true);
        return new Reply(200, state);
    }

    private void release(Offer offer) {
        var driver = drivers.get(offer.driverId());
        if (offer.offerId().equals(driver.offer)) {
            driver.offer = null;
            driver.until = null;
        }
    }

    /** The driver's own yes; false if it comes too late. */
    public synchronized boolean accept(UUID offerId) {
        var offer = offers.get(offerId);
        var ride = rides.get(offer.rideId());
        release(offer);
        if (!ride.status.equals("MATCHING") || offer.outcome() != null || !offer.expiresAt().isAfter(Instant.now())) {
            return false;
        }
        offers.put(offerId, offer.answered("ACCEPTED"));
        ride.status = "MATCHED";
        ride.driver = offer.driverId();
        drivers.get(offer.driverId()).ride = offer.rideId();
        events.update("MATCHED", offer.rideId(), offerId, offer.driverId());
        return true;
    }

    public synchronized void decline(UUID offerId) {
        var offer = offers.get(offerId);
        release(offer);
        if (offer.outcome() == null) {
            offers.put(offerId, offer.answered("DECLINED"));
            events.update("DECLINED", offer.rideId(), offerId, offer.driverId());
        }
    }

    public synchronized void cancel(UUID rideId) {
        rides.get(rideId).status = "CANCELLED";
        offers.values().stream().filter(o -> o.rideId().equals(rideId) && o.outcome() == null).toList().forEach(open -> {
            offers.put(open.offerId(), open.answered("WITHDRAWN"));
            release(open);
        });
        events.update("CANCELLED", rideId, null, null);
    }

    public synchronized String status(UUID rideId) {
        return rides.get(rideId).status;
    }

    public synchronized String driver(UUID rideId) {
        return rides.get(rideId).driver;
    }

    /** In the order in which they were made. */
    public synchronized List<Offer> offers(UUID rideId) {
        return new ArrayList<>(offers.values().stream().filter(o -> o.rideId().equals(rideId)).toList());
    }

    public List<String> asked(UUID rideId) {
        return offers(rideId).stream().map(Offer::driverId).toList();
    }

    /** Nobody is put to rest: no driver's row holds an offer that ended without an answer. */
    public synchronized boolean rests(String name) {
        var driver = drivers.get(name);
        return driver != null && driver.ride == null && driver.until != null;
    }
}
