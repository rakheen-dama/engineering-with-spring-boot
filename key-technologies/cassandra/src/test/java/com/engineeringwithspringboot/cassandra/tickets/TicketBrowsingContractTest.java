package com.engineeringwithspringboot.cassandra.tickets;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Ids;
import com.engineeringwithspringboot.cassandra.support.Trace;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 8: a 10,000-seat event, 100 seats sold. The venue map is right and reads at most one row per section;
 * a section page reads only that section's seats.
 */
@CassandraIntegrationTest
public abstract class TicketBrowsingContractTest {

    static final int SOLD = 100;

    @Autowired Map<String, TicketBrowsing> strategies;
    @Autowired Cql cql;

    protected abstract String strategy();

    TicketBrowsing browsing() {
        return strategies.get(strategy());
    }

    /** Lists the venue, sells every 100th ticket, and returns the tickets left. */
    List<Ticket> eventWithSales(long event) {
        var left = new ArrayList<>(Venue.tickets());
        browsing().list(event, left);
        for (int i = 0; i < SOLD; i++) {
            var sold = left.remove(i * 97 % left.size());
            browsing().sell(event, sold.sectionId(), sold.seatId());
        }
        return left;
    }

    @Test
    void theVenueMapIsRightAndReadsAtMostOneRowPerSection() {
        long event = Ids.fresh();
        var left = eventWithSales(event);

        var traced = cql.traced(() -> browsing().venue(event));
        var trace = Trace.of(cql.session(), traced.executions());

        assertThat(traced.result()).isEqualTo(summaries(left));
        assertThat(trace.mostLiveRowsByOneReplica())
                .as("the most rows any one replica read for the venue map of %d sections (%d tickets left). %d"
                        + " statements", Venue.SECTIONS, left.size(), traced.executions().size())
                .isLessThanOrEqualTo(Venue.SECTIONS);
    }

    @Test
    void aSectionPageReadsOnlyThatSection() {
        long event = Ids.fresh();
        var left = eventWithSales(event);
        var expected = left.stream().filter(t -> t.sectionId() == 7)
                .sorted(java.util.Comparator.comparingInt(Ticket::seatId)).toList();

        var traced = cql.traced(() -> browsing().section(event, 7));
        var trace = Trace.of(cql.session(), traced.executions());

        assertThat(traced.result()).isEqualTo(expected);
        assertThat(trace.mostLiveRowsByOneReplica()).as("rows read by a replica for section 7. %s", trace)
                .isEqualTo(expected.size());
    }

    static List<SectionSummary> summaries(List<Ticket> left) {
        var bySection = new TreeMap<Integer, SectionSummary>();
        for (var t : left) {
            bySection.merge(t.sectionId(), new SectionSummary(t.sectionId(), 1, t.price()),
                    (a, b) -> new SectionSummary(a.sectionId(), a.available() + 1, Math.min(a.priceFloor(), t.price())));
        }
        return List.copyOf(bySection.values());
    }
}
