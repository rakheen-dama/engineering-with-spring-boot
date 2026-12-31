package com.engineeringwithspringboot.showcase.uber.ride.rides;

import static com.engineeringwithspringboot.showcase.uber.ride.rides.RideStatus.MATCHING;

import com.engineeringwithspringboot.showcase.uber.ride.events.RideEvents;
import com.engineeringwithspringboot.showcase.uber.ride.support.ConnectionPool;
import com.engineeringwithspringboot.showcase.uber.ride.support.Deadline;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.support.Times;
import com.engineeringwithspringboot.showcase.uber.ride.support.Transactions;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/** Putting a ride to a driver, and what becomes of that (contracts/rides.md). */
@Component
class Offers {

    enum Answer { ACCEPT, DECLINE }

    enum Outcome { ACCEPTED, DECLINED, WITHDRAWN }

    /** {@code outcome}: null while it is open, and for good if it ran out. {@code over}: its end has passed. */
    record Offer(UUID offerId, UUID rideId, String driverId, Instant offeredAt, Instant expiresAt, Outcome outcome, boolean over) {
    }

    /** How the driver was found. Only shown, never decided by. */
    record Found(String region, Integer shard, Integer regionsAsked, Integer metres) {

        static final Found UNKNOWN = new Found(null, null, null, null);
    }

    private static final Logger log = LoggerFactory.getLogger(Offers.class);
    private static final int TRIES = 4;

    private final JdbcClient db;
    private final Transactions transactions;
    private final RideRows rides;
    private final Drivers drivers;
    private final DriverStates states;
    private final RideEvents events;

    Offers(JdbcClient db, Transactions transactions, RideRows rides, Drivers drivers, DriverStates states, RideEvents events) {
        this.db = db;
        this.transactions = transactions;
        this.rides = rides;
        this.drivers = drivers;
        this.states = states;
        this.events = events;
    }

    /** Asked again with the same id (the answer got lost), it says how the offer stands now. */
    Offer make(UUID rideId, UUID offerId, String driverId, Found found) {
        return transactions.run(() -> {
            var ride = rides.lock(rideId).orElseThrow(() -> new Refused(Code.NOT_FOUND));
            var before = find(offerId);
            if (before.isPresent()) {
                return before.filter(offer -> offer.rideId().equals(rideId)).orElseThrow(() -> new Refused(Code.NOT_FOUND));
            }
            if (ride.status() != MATCHING) {
                throw new Refused(Code.RIDE_CLOSED);
            }
            if (db.sql("SELECT EXISTS (SELECT FROM offers WHERE ride_id = ? AND outcome IS NULL AND expires_at > this_moment())")
                    .param(rideId).query(Boolean.class).single()) {
                throw new Refused(Code.OFFER_OPEN);
            }
            drivers.lock(driverId);
            if (db.sql("SELECT match_by - this_moment() < interval '5 seconds' FROM rides WHERE id = ?").param(rideId).query(Boolean.class)
                    .single()) {
                throw new Refused(Code.TOO_LATE);
            }
            var held = drivers.lease(driverId, offerId, ride.matchBy()).orElseThrow(() -> new Refused(Code.DRIVER_BUSY));
            db.sql("""
                            INSERT INTO offers (id, ride_id, driver_id, offered_at, expires_at, region, shard, regions_asked, metres)
                            VALUES (:id, :ride, :driver, :from, :until, :region, :shard, :regionsAsked, :metres)""")
                    .param("id", offerId).param("ride", rideId).param("driver", driverId)
                    .param("from", Times.parameter(held.from())).param("until", Times.parameter(held.until()))
                    .param("region", found.region()).param("shard", found.shard()).param("regionsAsked", found.regionsAsked())
                    .param("metres", found.metres()).update();
            return find(offerId).orElseThrow();
        });
    }

    /** The push failed: nobody has been asked, so nobody rests for it, also after its end. An answer that was faster stands. */
    Offer withdraw(UUID rideId, UUID offerId) {
        return transactions.run(() -> {
            rides.lock(rideId);
            var offer = find(offerId).filter(o -> o.rideId().equals(rideId)).orElseThrow(() -> new Refused(Code.NOT_FOUND));
            if (offer.outcome() != null) {
                return offer;
            }
            db.sql("UPDATE offers SET outcome = 'WITHDRAWN', not_pushed = true, answered_at = this_moment() WHERE id = ?").param(offerId)
                    .update();
            drivers.release(offer.driverId(), offerId);
            return find(offerId).orElseThrow();
        });
    }

    /** Any answer shows that there is somebody: it ends the rest, also one that comes too late. */
    DriverNow answer(String driverId, UUID offerId, Answer answer) {
        var rideId = db.sql("SELECT ride_id FROM offers WHERE id = ? AND driver_id = ?").params(offerId, driverId).query(UUID.class).optional()
                .orElseThrow(() -> new Refused(Code.NOT_FOUND));
        try {
            return transactions.run(() -> {
                var ride = rides.lock(rideId).orElseThrow();
                var offer = find(offerId).orElseThrow();
                if (answer == Answer.ACCEPT) {
                    accept(ride, offer);
                } else {
                    decline(offer);
                }
                return states.now(driverId);
            });
        } catch (Refused tooLate) {
            endRest(driverId, offerId);
            throw tooLate;
        }
    }

    /**
     * Tried again as long as the answer can wait. If it can't be done, they rest until they say something again; what the phone
     * must hear is the refusal.
     */
    private void endRest(String driverId, UUID offerId) {
        for (int i = 0; i < TRIES && Deadline.millisLeft() > ConnectionPool.WAIT; i++) {
            try {
                transactions.run(() -> {
                    drivers.release(driverId, offerId);
                    return null;
                });
                return;
            } catch (DataAccessException | TransactionException e) {
                log.warn("a rest couldn't be ended (try {}): {}", i + 1, e.getMostSpecificCause().getMessage());
            }
        }
    }

    /** All of it or nothing: the ride is still looking, the offer still open, and the driver on no other ride. */
    private void accept(RideRows.Locked ride, Offer offer) {
        if (offer.outcome() == Outcome.ACCEPTED) {
            return;                                        // the same yes again: its answer got lost
        }
        if (ride.status() != MATCHING) {
            throw new Refused(Code.RIDE_CLOSED);
        }
        if (offer.outcome() != null || offer.over()) {
            throw new Refused(Code.OFFER_OVER);
        }
        if (!drivers.take(offer.driverId(), ride.id())) {
            throw new Refused(Code.DRIVER_BUSY);
        }
        db.sql("UPDATE rides SET status = 'MATCHED', driver_id = ?, matched_at = this_moment() WHERE id = ?").params(offer.driverId(), ride.id())
                .update();
        end(offer, Outcome.ACCEPTED);
        events.matched(ride.id(), offer.offerId(), offer.driverId());
    }

    private void decline(Offer offer) {
        if (offer.outcome() == null) {
            end(offer, Outcome.DECLINED);
            drivers.release(offer.driverId(), offer.offerId());
            events.declined(offer.rideId(), offer.offerId(), offer.driverId());
        }
    }

    private void end(Offer offer, Outcome outcome) {
        db.sql("UPDATE offers SET outcome = ?, answered_at = this_moment() WHERE id = ?").params(outcome.name(), offer.offerId()).update();
    }

    private Optional<Offer> find(UUID offerId) {
        return db.sql("""
                        SELECT id, ride_id, driver_id, offered_at, expires_at, outcome, expires_at <= this_moment() AS over
                        FROM offers WHERE id = ?""").param(offerId).query(Offers::map).optional();
    }

    private static Offer map(ResultSet row, int n) throws SQLException {
        var outcome = row.getString("outcome");
        return new Offer(row.getObject("id", UUID.class), row.getObject("ride_id", UUID.class), row.getString("driver_id"),
                Times.read(row, "offered_at"), Times.read(row, "expires_at"), outcome == null ? null : Outcome.valueOf(outcome),
                row.getBoolean("over"));
    }
}
