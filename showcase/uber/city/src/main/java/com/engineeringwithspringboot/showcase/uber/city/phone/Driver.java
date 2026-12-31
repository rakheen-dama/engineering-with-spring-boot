package com.engineeringwithspringboot.showcase.uber.city.phone;

import com.engineeringwithspringboot.showcase.uber.city.kerbline.Answer;
import com.engineeringwithspringboot.showcase.uber.city.kerbline.Kerbline;
import com.engineeringwithspringboot.showcase.uber.city.map.Place;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/**
 * One of the city's own drivers from the start of a shift to its end (contracts/phone.md, "The city's phones"). A push only says
 * "look": what they see, and so what they do, is always Kerbline's answer to {@code GET /api/driver}. One thread does it all, so
 * nobody says yes while going home.
 */
final class Driver implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(Driver.class);

    private static final long THINKS = Duration.ofSeconds(2).toNanos();
    private static final long LOOKS_EVERY = Duration.ofSeconds(2).toNanos();      // with an offer or a ride on the screen
    private static final long LISTENS_ON = Duration.ofSeconds(10).toNanos();      // after going off duty

    /** Who they are, and how they behave. */
    record Kind(String id, String name, String car, String plate, boolean silent, Duration ride) {
    }

    /** An offer on the screen. Answered ones stay in here until Kerbline no longer shows them. */
    private static final class Card {
        private final String offerId;
        private final long since = System.nanoTime();
        private final long ends;
        private boolean answered;

        private Card(String offerId, long ends) {
            this.offerId = offerId;
            this.ends = ends;
        }

        private boolean over() {
            return System.nanoTime() - ends >= 0;
        }
    }

    private static final class Trip {
        private final String rideId;
        private final Place destination;
        private final long since = System.nanoTime();
        private boolean pickedUp;

        private Trip(String rideId, Place destination) {
            this.rideId = rideId;
            this.destination = destination;
        }
    }

    private final Kind kind;
    private final Kerbline kerbline;
    private final Semaphore introductions;
    private final Consumer<Answer> refused;
    private final Wheels wheels;
    private final Phone phone;
    private final Semaphore nudges = new Semaphore(0);

    private volatile boolean goingHome;
    private volatile boolean home;
    private volatile Trip trip;
    private Card card;
    private boolean known;                                          // whether the last look got an answer
    private long looked;

    /**
     * @param introductions how many introduce themselves at once, of all
     * @param refused       told if Kerbline won't have this person as a driver, ever
     */
    Driver(Kind kind, Wheels wheels, Kerbline kerbline, Semaphore introductions, Consumer<Answer> refused) {
        this.kind = kind;
        this.wheels = wheels;
        this.kerbline = kerbline;
        this.introductions = introductions;
        this.refused = refused;
        this.phone = new Phone(kind.id(), wheels, kerbline, this::goHome);
    }

    boolean onDuty() {
        return phone.heard() && !home;
    }

    boolean silent() {
        return kind.silent();
    }

    boolean onRide() {
        return trip != null && !home;
    }

    /** Off duty: somebody else may take the number. */
    boolean home() {
        return home;
    }

    /** There is a push. */
    void look() {
        nudges.release();
    }

    /** Off duty as soon as there is no ride. */
    void goHome() {
        goingHome = true;
        nudges.release();
    }

    @Override
    public void run() {
        try {
            if (introduced()) {
                var pinging = Thread.ofVirtual().name("phone-" + kind.id()).start(phone::run);
                try {
                    work();
                    phone.goOff();
                } finally {
                    pinging.interrupt();
                }
            }
            home = true;
            declineWhatStillComes();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();                     // the city stops: phones just go silent
        } catch (RuntimeException e) {
            log.error("{} has dropped the phone", kind.id(), e);
        } finally {
            home = true;
        }
    }

    /** False if they were sent home first, or can't be a driver. */
    private boolean introduced() throws InterruptedException {
        while (!goingHome) {
            introductions.acquire();
            try {
                var answer = kerbline.say(kind.id(), HttpMethod.PUT, "/api/me",
                        Map.of("name", kind.name(), "car", kind.car(), "plate", kind.plate()));
                if (answer.ok()) {
                    kerbline.ping(kind.id(), "/api/driver/back", null);
                    return true;
                }
                if (answer.refusesThePerson()) {
                    refused.accept(answer);
                    return false;
                }
            } finally {
                introductions.release();
            }
            nudges.tryAcquire(2, TimeUnit.SECONDS);
        }
        return false;
    }

    private void work() throws InterruptedException {
        lookNow();
        while (true) {
            act();
            if (goingHome && known && trip == null && (card == null || card.answered)) {
                return;
            }
            if (nudges.tryAcquire(untilNext(), TimeUnit.NANOSECONDS)) {
                nudges.drainPermits();
                lookNow();
            } else if (System.nanoTime() - looked >= LOOKS_EVERY) {
                lookNow();
            }
        }
    }

    private void lookNow() {
        see(kerbline.look(kind.id(), "/api/driver"));
        looked = System.nanoTime();
    }

    private void see(Answer answer) {
        known = answer.ok();
        if (!known) {
            return;
        }
        var ride = answer.body().path("ride");
        var id = ride.path("rideId").asString(null);
        if (id == null) {
            done();                                                 // over, or cancelled by the rider
        } else {
            if (trip == null || !trip.rideId.equals(id)) {
                trip = new Trip(id, place(ride.path("destination")));
                wheels.errand(place(ride.path("pickup")));
            }
            if (ride.path("status").asString("").equals("PICKED_UP")) {
                pickedUp();
            }
        }
        var offer = answer.body().path("offer");
        var offerId = offer.path("offerId").asString(null);
        if (offerId == null) {
            card = null;
        } else if (card == null || !card.offerId.equals(offerId)) {
            var left = Duration.between(Instant.parse(answer.body().path("serverTime").asString()), Instant.parse(offer.path("expiresAt").asString()));
            card = new Card(offerId, System.nanoTime() + left.toNanos());
        }
    }

    private void act() {
        long now = System.nanoTime();
        if (card != null && !card.answered) {
            if (goingHome) {
                answer("DECLINE");
            } else if (!kind.silent() && now - card.since >= THINKS) {
                answer("ACCEPT");
            }
        }
        if (trip != null && !trip.pickedUp && now - trip.since >= kind.ride().toNanos() / 2) {
            step("pickup");
        }
        if (trip != null && trip.pickedUp && now - trip.since >= kind.ride().toNanos()) {
            step("complete");
        }
    }

    private void answer(String what) {
        var now = card;
        now.answered = true;
        var answer = kerbline.say(kind.id(), HttpMethod.PUT, "/api/driver/offers/" + now.offerId, Map.of("answer", what), () -> !now.over());
        if (answer.ok()) {
            see(answer);
        } else {
            known = false;                                          // too late, or theirs and the answer got lost: look
            nudges.release();
        }
    }

    private void step(String what) {
        var answer = kerbline.say(kind.id(), HttpMethod.POST, "/api/rides/" + trip.rideId + "/" + what, null);
        if (answer.ok()) {
            if (what.equals("pickup")) {
                pickedUp();
            } else {
                done();
            }
        } else {
            looked = System.nanoTime();
            known = false;                                          // look in 2 s, and then try again
        }
    }

    private void pickedUp() {
        if (!trip.pickedUp) {
            trip.pickedUp = true;
            wheels.errand(trip.destination);
        }
    }

    private void done() {
        if (trip != null) {
            trip = null;
            wheels.errand(null);
        }
    }

    /** Until something is due: the answer, the next step of the ride, the next look. */
    private long untilNext() {
        if (card == null && trip == null && known) {
            return Long.MAX_VALUE;
        }
        long now = System.nanoTime();
        long next = LOOKS_EVERY - (now - looked);
        if (card != null && !card.answered && !kind.silent()) {
            next = Math.min(next, THINKS - (now - card.since));
        }
        if (trip != null && known) {
            next = Math.min(next, kind.ride().toNanos() / (trip.pickedUp ? 1 : 2) - (now - trip.since));
        }
        return Math.max(next, 0);
    }

    /** A search may have chosen them a moment before. */
    private void declineWhatStillComes() throws InterruptedException {
        long end = System.nanoTime() + LISTENS_ON;
        while (nudges.tryAcquire(end - System.nanoTime(), TimeUnit.NANOSECONDS)) {
            nudges.drainPermits();
            card = null;
            see(kerbline.look(kind.id(), "/api/driver"));
            if (card != null) {
                answer("DECLINE");
            }
        }
    }

    private static Place place(JsonNode node) {
        return new Place(node.path("lat").asDouble(), node.path("lng").asDouble());
    }
}
