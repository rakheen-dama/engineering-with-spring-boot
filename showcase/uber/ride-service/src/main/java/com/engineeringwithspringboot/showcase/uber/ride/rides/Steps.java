package com.engineeringwithspringboot.showcase.uber.ride.rides;

import static com.engineeringwithspringboot.showcase.uber.ride.rides.RideStatus.CANCELLED;
import static com.engineeringwithspringboot.showcase.uber.ride.rides.RideStatus.COMPLETED;
import static com.engineeringwithspringboot.showcase.uber.ride.rides.RideStatus.MATCHED;
import static com.engineeringwithspringboot.showcase.uber.ride.rides.RideStatus.MATCHING;
import static com.engineeringwithspringboot.showcase.uber.ride.rides.RideStatus.PICKED_UP;

import com.engineeringwithspringboot.showcase.uber.ride.events.RideEvents;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.support.Transactions;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What the ride's rider and driver do with it (contracts/rides.md, "Every step"). Each step locks the ride first: of two at the
 * same moment the first one counts, and the other is told how the ride is now. The same step again changes nothing.
 */
@Component
class Steps {

    private record Open(UUID id, String driverId) {
    }

    private final JdbcClient db;
    private final Transactions transactions;
    private final RideRows rides;
    private final Drivers drivers;
    private final RideViews views;
    private final RideEvents events;

    Steps(JdbcClient db, Transactions transactions, RideRows rides, Drivers drivers, RideViews views, RideEvents events) {
        this.db = db;
        this.transactions = transactions;
        this.rides = rides;
        this.drivers = drivers;
        this.views = views;
        this.events = events;
    }

    /**
     * {@code seen} is what the caller saw when they pressed the button, the search or the match. A driver may have accepted a
     * moment before: then the search can't be cancelled any more, and the match isn't, because nobody has said so.
     */
    RidePage cancel(String personId, UUID rideId, RideStatus seen) {
        return transactions.run(() -> {
            var ride = rides.lockFor(personId, rideId);
            if (ride.status() != CANCELLED) {
                if (ride.status() != seen) {
                    throw ride.changed();
                }
                db.sql("UPDATE rides SET status = 'CANCELLED', cancelled_by = ?, ended_at = this_moment() WHERE id = ?")
                        .params(personId.equals(ride.riderId()) ? "RIDER" : "DRIVER", rideId).update();
                if (seen == MATCHING) {
                    endSearch(rideId);
                } else {
                    drivers.free(ride.driverId(), rideId);
                }
            }
            return views.page(rideId);
        });
    }

    RidePage pickUp(String driverId, UUID rideId) {
        return transactions.run(() -> {
            var ride = lockForDriver(driverId, rideId);
            if (ride.status() != PICKED_UP) {
                if (ride.status() != MATCHED) {
                    throw ride.changed();
                }
                db.sql("UPDATE rides SET status = 'PICKED_UP', picked_up_at = this_moment() WHERE id = ?").param(rideId).update();
            }
            return views.page(rideId);
        });
    }

    RidePage complete(String driverId, UUID rideId) {
        return transactions.run(() -> {
            var ride = lockForDriver(driverId, rideId);
            if (ride.status() != COMPLETED) {
                if (ride.status() != PICKED_UP) {
                    throw ride.changed();
                }
                db.sql("UPDATE rides SET status = 'COMPLETED', ended_at = this_moment() WHERE id = ?").param(rideId).update();
                drivers.free(driverId, rideId);
            }
            return views.page(rideId);
        });
    }

    private RideRows.Locked lockForDriver(String driverId, UUID rideId) {
        var ride = rides.lockFor(driverId, rideId);
        if (!driverId.equals(ride.driverId())) {
            throw new Refused(Code.NOT_FOUND);
        }
        return ride;
    }

    /** Whoever is looking at the offer is free at once, not when it ends. */
    private void endSearch(UUID rideId) {
        var open = db.sql("""
                        UPDATE offers SET outcome = 'WITHDRAWN', answered_at = this_moment()
                        WHERE ride_id = ? AND outcome IS NULL AND expires_at > this_moment() RETURNING id, driver_id""")
                .param(rideId).query(Open.class).optional().orElse(new Open(null, null));
        if (open.id() != null) {
            drivers.release(open.driverId(), open.id());
        }
        events.cancelled(rideId, open.id(), open.driverId());
    }
}
