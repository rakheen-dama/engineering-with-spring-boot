package com.engineeringwithspringboot.contention.seats;

import com.engineeringwithspringboot.contention.Event;
import com.engineeringwithspringboot.contention.EventRepository;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Creates an event with a rectangular seat map (rows A..Z, seats 1..n) and looks seats up. */
@Component
public class SeatedEvents {

    private final EventRepository events;
    private final JdbcClient jdbc;

    public SeatedEvents(EventRepository events, JdbcClient jdbc) {
        this.events = events;
        this.jdbc = jdbc;
    }

    @Transactional
    public Event create(String name, int rows, int seatsPerRow) {
        if (rows < 1 || rows > 26 || seatsPerRow < 1) {
            throw new IllegalArgumentException("rows must be 1..26 and seatsPerRow >= 1");
        }
        var event = events.save(new Event(name, rows * seatsPerRow));
        jdbc.sql("""
                        insert into seats (event_id, row_label, seat_number)
                        select :eventId, chr(64 + r), s
                        from generate_series(1, :rows) as r,
                             generate_series(1, :seatsPerRow) as s
                        """)
                .param("eventId", event.getId())
                .param("rows", rows)
                .param("seatsPerRow", seatsPerRow)
                .update();
        return event;
    }

    public long seatId(long eventId, String label) {
        var seat = SeatLabel.parse(label);
        return jdbc.sql("""
                        select id from seats
                        where event_id = :eventId and row_label = :row and seat_number = :number
                        """)
                .param("eventId", eventId)
                .param("row", seat.row())
                .param("number", seat.number())
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new SeatNotFoundException("Seat %s not found for event %d".formatted(seat, eventId)));
    }

    public List<SeatRef> seats(long eventId) {
        return jdbc.sql("select id, row_label, seat_number from seats where event_id = :eventId order by row_label, seat_number")
                .param("eventId", eventId)
                .query(SeatRef.MAPPER)
                .list();
    }
}
