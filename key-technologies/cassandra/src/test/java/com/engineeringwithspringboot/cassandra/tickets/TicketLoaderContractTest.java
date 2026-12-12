package com.engineeringwithspringboot.cassandra.tickets;

import static org.assertj.core.api.Assertions.assertThat;

import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import com.datastax.oss.driver.api.core.metadata.Node;
import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Ids;
import com.engineeringwithspringboot.cassandra.support.Nodes;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 8b: loading 10,000 tickets over 40 section partitions. Every row is stored; every row goes to a
 * coordinator that holds a copy of it (the {@code tickets} keyspace keeps two copies on three nodes, so a node
 * holds about two thirds of the partitions); and Cassandra warns about nothing.
 */
@CassandraIntegrationTest
public abstract class TicketLoaderContractTest {

    @Autowired Map<String, TicketLoader> strategies;
    @Autowired Cql cql;

    protected abstract String strategy();

    @Test
    void everyRowGoesStraightToAReplicaWithoutWarnings() {
        long event = Ids.fresh();
        var tickets = Venue.tickets();
        var sent = strategies.get(strategy()).load(event, tickets);

        var tokenMap = cql.session().getMetadata().getTokenMap().orElseThrow();
        long forwarded = 0;
        var coordinators = new TreeMap<String, Long>();
        for (var request : sent) {
            Node coordinator = request.execution().getCoordinator();
            coordinators.merge(Nodes.nameOf(coordinator), 1L, Long::sum);
            forwarded += request.rows().stream()
                    .filter(row -> !tokenMap.getReplicas("tickets", row.getRoutingKey()).contains(coordinator))
                    .count();
        }
        var warnings = sent.stream().flatMap(s -> s.execution().getWarnings().stream()).distinct().toList();
        long stored = 0;
        for (int section = 1; section <= Venue.SECTIONS; section++) {
            stored += cql.execute(SimpleStatement.newInstance("SELECT COUNT(*) FROM tickets.tickets_by_section"
                    + " WHERE event_id = ? AND section_id = ?", event, section)).one().getLong(0);
        }
        System.out.printf("%s: %d requests for %d rows, coordinators %s, %d rows forwarded%n",
                strategy(), sent.size(), tickets.size(), coordinators, forwarded);

        assertThat(stored).as("rows stored").isEqualTo(tickets.size());
        assertThat(forwarded)
                .as("rows whose coordinator holds no copy, so it forwards them (%d requests, coordinators %s)",
                        sent.size(), coordinators)
                .isZero();
        assertThat(warnings).as("warnings Cassandra sent back").isEmpty();
    }
}
