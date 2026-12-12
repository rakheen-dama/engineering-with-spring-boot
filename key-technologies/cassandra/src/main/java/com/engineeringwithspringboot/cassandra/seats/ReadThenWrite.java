package com.engineeringwithspringboot.cassandra.seats;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.OptionalLong;
import org.springframework.stereotype.Component;

/**
 * Episode 6 ❌: read the seat, and if nobody holds it, write this buyer in. Each step is at QUORUM, so each is
 * consistent on its own, but nothing joins them: two buyers can both read "free" before either writes. Both are
 * told the seat is theirs; both INSERTs succeed (an INSERT is an upsert); the row keeps whichever write has the
 * later timestamp, and the other buyer pays for a seat they don't have.
 */
@Component("read-then-write")
class ReadThenWrite implements SeatHolds {

    private final Cql cql;
    private final PreparedStatement select;
    private final PreparedStatement insert;

    ReadThenWrite(Cql cql) {
        this.cql = cql;
        this.select = cql.prepare("SELECT holder FROM tickets.seat_holds WHERE event_id = ? AND seat = ?");
        this.insert = cql.prepare("INSERT INTO tickets.seat_holds (event_id, seat, holder) VALUES (?, ?, ?)");
    }

    @Override
    public boolean hold(long eventId, String seat, long buyer) {
        var held = cql.execute(select.bind(eventId, seat).setConsistencyLevel(QUORUM)).one();
        if (held != null) return held.getLong("holder") == buyer;
        cql.execute(insert.bind(eventId, seat, buyer).setConsistencyLevel(QUORUM));
        return true;
    }

    @Override
    public OptionalLong holder(long eventId, String seat) {
        var row = cql.execute(select.bind(eventId, seat).setConsistencyLevel(QUORUM)).one();
        return row == null ? OptionalLong.empty() : OptionalLong.of(row.getLong("holder"));
    }
}
