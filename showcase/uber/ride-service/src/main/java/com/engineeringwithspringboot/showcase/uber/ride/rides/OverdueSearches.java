package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.events.RideEvents;
import com.engineeringwithspringboot.showcase.uber.ride.support.DatabaseLog;
import com.engineeringwithspringboot.showcase.uber.ride.support.Transactions;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Nobody waits longer than a minute, whatever has become of the search (contracts/rides.md, "The minute is over"). No offer ends
 * after {@code match_by}, so once that has come nobody can accept any more. An acceptance that has the row at this moment stands.
 */
@Component
class OverdueSearches {

    private static final int AT_ONCE = 100;

    private final JdbcClient db;
    private final Transactions transactions;
    private final RideEvents events;
    private final DatabaseLog log;

    OverdueSearches(JdbcClient db, Transactions transactions, RideEvents events, DatabaseLog log) {
        this.db = db;
        this.transactions = transactions;
        this.events = events;
        this.log = log;
    }

    @Scheduled(fixedDelayString = "${ride.jobs.overdue-every}")
    void sweep() {
        log.round("closing overdue searches", () -> {
            int closed;
            do {
                closed = transactions.run(() -> close(db.sql("""
                                UPDATE rides SET status = 'NO_DRIVERS', ended_at = this_moment() WHERE id IN (
                                    SELECT id FROM rides WHERE status = 'MATCHING' AND match_by <= (SELECT this_moment())
                                    ORDER BY match_by LIMIT ? FOR UPDATE SKIP LOCKED)
                                RETURNING id""").param(AT_ONCE)));
            } while (closed == AT_ONCE);
        });
    }

    /** The same for one ride. Before its minute is over it changes nothing, whatever the caller's clock says. */
    void giveUp(UUID rideId) {
        transactions.run(() -> close(db.sql("""
                UPDATE rides SET status = 'NO_DRIVERS', ended_at = this_moment()
                WHERE id = ? AND status = 'MATCHING' AND match_by <= this_moment() RETURNING id""").param(rideId)));
    }

    private int close(JdbcClient.StatementSpec update) {
        List<UUID> closed = update.query(UUID.class).list();
        closed.forEach(events::nobodyFound);
        return closed.size();
    }
}
