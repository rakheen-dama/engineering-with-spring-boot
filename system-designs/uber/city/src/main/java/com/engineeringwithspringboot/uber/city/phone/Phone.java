package com.engineeringwithspringboot.uber.city.phone;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.city.ping.PingPolicy;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.random.RandomGenerator;

/** One driver with their phone: where they are, what the app sends, and what they do when a ride is offered. */
public class Phone {

    /** What the driver does with an offer. By HAND: nothing until {@link #answer} is called. */
    public enum Behaviour { ACCEPT, DECLINE, SILENT, BY_HAND }

    private final String driverId;
    private final Gateway gateway;
    private final PingPolicy policy;
    private final String session = UUID.randomUUID().toString();       // one per start of the app
    private final AtomicLong seq = new AtomicLong();
    private final Map<UUID, Offer> offers = new LinkedHashMap<>();

    private Place place;
    private Place pinged;
    private Instant pingedAt;
    private int pings;
    private Place goingTo;
    private Instant restsUntil = Instant.EPOCH;
    private volatile Behaviour behaviour = Behaviour.ACCEPT;
    private volatile Duration thinks;
    private volatile Duration rides;
    private volatile boolean online = true;
    private volatile UUID rideId;

    Phone(String driverId, Place place, Gateway gateway, PingPolicy policy, Duration thinks) {
        this.driverId = driverId;
        this.place = place;
        this.gateway = gateway;
        this.policy = policy;
        this.thinks = thinks;
    }

    public String driverId() {
        return driverId;
    }

    public Phone behaves(Behaviour behaviour) {
        this.behaviour = behaviour;
        return this;
    }

    public Phone thinksFor(Duration thinks) {
        this.thinks = thinks;
        return this;
    }

    /** Drives accepted rides to their end by itself, in this time. */
    Phone ridesTake(Duration rides) {
        this.rides = rides;
        return this;
    }

    /** Switched off, or out of reach: nothing goes out and nothing comes in. */
    public Phone online(boolean online) {
        this.online = online;
        return this;
    }

    public synchronized Place place() {
        return place;
    }

    /** Where the last ping put the driver. */
    public synchronized Place pinged() {
        return pinged;
    }

    public synchronized int pings() {
        return pings;
    }

    public String session() {
        return session;
    }

    /** One second on the road, and the app's look at whether anybody has to know (episode 4). */
    public synchronized void drive(Place to, Instant now) {
        double step = place.metresTo(to);
        place = to;
        if (pinged == null || policy.due(Duration.between(pingedAt, now), pinged.metresTo(place), step)) {
            ping(now);
        }
    }

    /** Says where the driver is, now. */
    public synchronized boolean ping(Instant now) {
        if (!online) {
            return false;
        }
        pinged = place;
        pingedAt = now;
        pings++;
        return gateway.ping(driverId, session, seq.incrementAndGet(), place.lat(), place.lng());
    }

    /** A second of a simulated shift: to some corner of the district at 8 m/s, then a rest of up to a minute and a half. */
    synchronized void wander(Place centre, double radius, Instant now, RandomGenerator random) {
        if (goingTo == null) {
            goingTo = centre.plus(random.nextDouble(-radius, radius), random.nextDouble(-radius, radius));
        }
        if (now.isBefore(restsUntil)) {
            drive(place, now);
            return;
        }
        drive(place.towards(goingTo, 8), now);
        if (place.equals(goingTo)) {
            goingTo = null;
            restsUntil = now.plusSeconds(random.nextInt(90));
        }
    }

    /** The push provider may deliver twice; the phone shows an offer once. */
    void receive(Offer offer) {
        synchronized (offers) {
            if (!online || offers.putIfAbsent(offer.offerId(), offer) != null) {
                return;
            }
        }
        var does = behaviour;
        if (does == Behaviour.ACCEPT || does == Behaviour.DECLINE) {
            Thread.ofVirtual().name("driver-" + driverId).start(() -> {
                try {
                    Thread.sleep(thinks);
                    if (answer(offer, does == Behaviour.ACCEPT) == 200 && rides != null) {
                        Thread.sleep(rides);
                        pickUp();
                        complete();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
    }

    public List<Offer> offers() {
        synchronized (offers) {
            return List.copyOf(offers.values());
        }
    }

    /** The driver's answer: 200 the ride is theirs, 204 declined, 409 too late. */
    public int answer(Offer offer, boolean accept) {
        int status = gateway.answer(driverId, offer.rideId(), offer.offerId(), accept);
        if (status == 200) {
            rideId = offer.rideId();
        }
        return status;
    }

    public int pickUp() {
        return gateway.step(driverId, rideId, "pickup");
    }

    public int complete() {
        return gateway.step(driverId, rideId, "complete");
    }

    public UUID rideId() {
        return rideId;
    }
}
