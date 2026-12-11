package com.engineeringwithspringboot.cassandra.tickets;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.ONE;
import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;

/**
 * Episode 8 ❌: the first schema in the lesson, one partition per event with every ticket in it. The section page
 * is a slice of it, fine. But the venue map needs each section's count and cheapest price, so every view reads the
 * whole event (10,000 tickets for a stadium) and adds them up in the app; the most popular events, the ones viewed
 * most, are the biggest partitions and all on the same two replicas.
 */
@Component("event-partition")
class EventPartition implements TicketBrowsing {

    private final Cql cql;
    private final PreparedStatement insert;
    private final PreparedStatement delete;
    private final PreparedStatement all;
    private final PreparedStatement section;

    EventPartition(Cql cql) {
        this.cql = cql;
        this.insert = cql.prepare(
                "INSERT INTO tickets.tickets_by_event (event_id, section_id, seat_id, price) VALUES (?, ?, ?, ?)");
        this.delete = cql.prepare(
                "DELETE FROM tickets.tickets_by_event WHERE event_id = ? AND section_id = ? AND seat_id = ?");
        this.all = cql.prepare("SELECT section_id, price FROM tickets.tickets_by_event WHERE event_id = ?");
        this.section = cql.prepare("SELECT section_id, seat_id, price FROM tickets.tickets_by_event"
                + " WHERE event_id = ? AND section_id = ?");
    }

    @Override
    public void list(long eventId, List<Ticket> tickets) {
        cql.executeAll(tickets.stream().map(t -> insert.bind(eventId, t.sectionId(), t.seatId(), t.price())
                .setConsistencyLevel(QUORUM)).toList());
    }

    @Override
    public void sell(long eventId, int sectionId, int seatId) {
        cql.execute(delete.bind(eventId, sectionId, seatId).setConsistencyLevel(QUORUM));
    }

    @Override
    public List<SectionSummary> venue(long eventId) {
        Map<Integer, SectionSummary> sections = new TreeMap<>();
        for (var row : cql.execute(all.bind(eventId).setConsistencyLevel(ONE))) {
            int id = row.getInt("section_id"), price = row.getInt("price");
            sections.merge(id, new SectionSummary(id, 1, price),
                    (a, b) -> new SectionSummary(id, a.available() + 1, Math.min(a.priceFloor(), price)));
        }
        return List.copyOf(sections.values());
    }

    @Override
    public List<Ticket> section(long eventId, int sectionId) {
        return cql.execute(section.bind(eventId, sectionId).setConsistencyLevel(ONE)).all().stream()
                .map(r -> new Ticket(r.getInt("section_id"), r.getInt("seat_id"), r.getInt("price"))).toList();
    }
}
