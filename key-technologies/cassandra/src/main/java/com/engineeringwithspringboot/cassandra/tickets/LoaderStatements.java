package com.engineeringwithspringboot.cassandra.tickets;

import com.datastax.oss.driver.api.core.cql.BoundStatement;
import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.engineeringwithspringboot.cassandra.support.Cql;
import org.springframework.stereotype.Component;

/** The one INSERT both loaders send, prepared: so the driver knows each row's partition key (its routing key). */
@Component
class LoaderStatements {

    private final PreparedStatement insert;

    LoaderStatements(Cql cql) {
        this.insert = cql.prepare(
                "INSERT INTO tickets.tickets_by_section (event_id, section_id, seat_id, price) VALUES (?, ?, ?, ?)");
    }

    BoundStatement insert(long eventId, Ticket ticket) {
        return insert.bind(eventId, ticket.sectionId(), ticket.seatId(), ticket.price());
    }
}
