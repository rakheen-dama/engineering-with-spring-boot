package com.engineeringwithspringboot.apidesign.inventory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The inventory service's one query, shared by its REST and gRPC faces. */
@Component
public class Seats {

    private final JdbcClient jdbc;

    public Seats(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Ticket id to "still for sale", in the order asked; ids that are not this event's are left out. */
    public Map<Long, Boolean> check(long eventId, List<Long> ticketIds) {
        var available = new LinkedHashMap<Long, Boolean>();
        jdbc.sql("SELECT id, booking_id IS NULL AS available FROM tickets WHERE event_id = ? AND id = ANY(?) ORDER BY id")
                .params(eventId, ticketIds.toArray(Long[]::new))
                .query((rs, n) -> available.put(rs.getLong("id"), rs.getBoolean("available"))).list();
        return available;
    }
}
