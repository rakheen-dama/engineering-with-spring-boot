package com.engineeringwithspringboot.cassandra.tickets;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.ONE;
import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;

import com.datastax.oss.driver.api.core.cql.BatchStatement;
import com.datastax.oss.driver.api.core.cql.DefaultBatchType;
import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.engineeringwithspringboot.cassandra.support.Cql;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Episode 8: shape the tables after the pages. Tickets are partitioned by event <em>and section</em>, so a
 * section page is one small partition and a big event is spread over many nodes. The venue map gets its own
 * table, {@code event_sections}: one row per section with its count and price floor, written by the app whenever a
 * section changes. The map reads one row per section instead of every ticket.
 *
 * <p>Selling a seat changes two partitions (the seat's section and the event's summary). A logged batch makes the
 * pair all-or-nothing: if the coordinator fails halfway, the batchlog replays the rest. It doesn't isolate them
 * (a reader can see one change before the other), and two sales in one section at once can race on the summary;
 * the map is allowed to be a little off, as Ticketmaster's "100+" is.
 */
@Component("section-summary")
class SectionSummaries implements TicketBrowsing {

    private final Cql cql;
    private final PreparedStatement insert;
    private final PreparedStatement delete;
    private final PreparedStatement section;
    private final PreparedStatement summarize;
    private final PreparedStatement venue;

    SectionSummaries(Cql cql) {
        this.cql = cql;
        this.insert = cql.prepare(
                "INSERT INTO tickets.tickets_by_section (event_id, section_id, seat_id, price) VALUES (?, ?, ?, ?)");
        this.delete = cql.prepare(
                "DELETE FROM tickets.tickets_by_section WHERE event_id = ? AND section_id = ? AND seat_id = ?");
        this.section = cql.prepare(
                "SELECT section_id, seat_id, price FROM tickets.tickets_by_section WHERE event_id = ? AND section_id = ?");
        this.summarize = cql.prepare(
                "INSERT INTO tickets.event_sections (event_id, section_id, available, price_floor) VALUES (?, ?, ?, ?)");
        this.venue = cql.prepare(
                "SELECT section_id, available, price_floor FROM tickets.event_sections WHERE event_id = ?");
    }

    @Override
    public void list(long eventId, List<Ticket> tickets) {
        // One write per ticket, each sent straight to a replica of its section (episode 8b), then one summary
        // row per section.
        cql.executeAll(tickets.stream().map(t -> insert.bind(eventId, t.sectionId(), t.seatId(), t.price())
                .setConsistencyLevel(QUORUM)).toList());
        var bySection = tickets.stream().collect(Collectors.groupingBy(Ticket::sectionId));
        cql.executeAll(bySection.keySet().stream().map(id -> {
            var seats = section(eventId, id);
            return summarize.bind(eventId, id, seats.size(), floor(seats)).setConsistencyLevel(QUORUM);
        }).toList());
    }

    @Override
    public void sell(long eventId, int sectionId, int seatId) {
        var left = section(eventId, sectionId).stream().filter(t -> t.seatId() != seatId).toList();
        cql.execute(BatchStatement.newInstance(DefaultBatchType.LOGGED,
                        delete.bind(eventId, sectionId, seatId),
                        summarize.bind(eventId, sectionId, left.size(), floor(left)))
                .setConsistencyLevel(QUORUM));
    }

    @Override
    public List<SectionSummary> venue(long eventId) {
        return cql.execute(venue.bind(eventId).setConsistencyLevel(ONE)).all().stream()
                .map(r -> new SectionSummary(r.getInt("section_id"), r.getInt("available"), r.getInt("price_floor")))
                .filter(s -> s.available() > 0)
                .toList();
    }

    @Override
    public List<Ticket> section(long eventId, int sectionId) {
        return cql.execute(section.bind(eventId, sectionId).setConsistencyLevel(ONE)).all().stream()
                .map(r -> new Ticket(r.getInt("section_id"), r.getInt("seat_id"), r.getInt("price"))).toList();
    }

    private static int floor(List<Ticket> seats) {
        return seats.stream().mapToInt(Ticket::price).min().orElse(0);
    }
}
