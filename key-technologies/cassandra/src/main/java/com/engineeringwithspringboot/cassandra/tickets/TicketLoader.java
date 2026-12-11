package com.engineeringwithspringboot.cassandra.tickets;

import com.datastax.oss.driver.api.core.cql.BoundStatement;
import com.datastax.oss.driver.api.core.cql.ExecutionInfo;
import java.util.List;

/**
 * Episode 8b: loading an event's tickets into {@code tickets_by_section}, thousands of rows over many partitions.
 * Returns every request sent: the rows it carried and how it went (its coordinator, Cassandra's warnings).
 */
public interface TicketLoader {

    record Sent(List<BoundStatement> rows, ExecutionInfo execution) {
    }

    List<Sent> load(long eventId, List<Ticket> tickets);
}
