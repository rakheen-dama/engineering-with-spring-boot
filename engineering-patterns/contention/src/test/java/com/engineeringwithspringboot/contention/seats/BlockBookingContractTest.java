package com.engineeringwithspringboot.contention.seats;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.contention.ContentionIntegrationTest;
import com.engineeringwithspringboot.contention.Race;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 4: groups of four, all at once. No seat sold twice, every block really adjacent. */
@ContentionIntegrationTest
abstract class BlockBookingContractTest {

    static final int ROWS = 10;
    static final int SEATS_PER_ROW = 20;
    static final int GROUP_SIZE = 4;

    @Autowired
    Map<String, BlockBookingStrategy> strategies;

    @Autowired
    SeatedEvents seatedEvents;

    @Autowired
    JdbcClient jdbc;

    protected abstract String strategy();

    @Test
    void groupsNeverShareASeat() throws Exception {
        long eventId = seatedEvents.create("groups", ROWS, SEATS_PER_ROW).getId();
        int groups = ROWS * SEATS_PER_ROW;   // far more groups than blocks

        var outcomes = Race.run(groups,
                i -> strategies.get(strategy()).bookBlock(eventId, GROUP_SIZE, "group-" + i));

        var blocks = Race.values(outcomes).stream()
                .filter(r -> r instanceof BlockResult.Booked)
                .map(r -> ((BlockResult.Booked) r).seats())
                .toList();
        long doubleSoldSeats = jdbc.sql("""
                        select count(*) from (
                          select seat_id from bookings where event_id = :eventId
                          group by seat_id having count(*) > 1
                        ) as doubles
                        """)
                .param("eventId", eventId).query(Long.class).single();

        System.out.printf("[%s] blocks booked=%d doubleSoldSeats=%d failures=%d%n",
                strategy(), blocks.size(), doubleSoldSeats, Race.failures(outcomes));

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(doubleSoldSeats).as("seats sold to more than one group").isZero();
            softly.assertThat(blocks).as("every block is %d seats".formatted(GROUP_SIZE))
                    .allSatisfy(seats -> assertThat(seats).hasSize(GROUP_SIZE));
            softly.assertThat(blocks).as("every block is adjacent in one row")
                    .allSatisfy(seats -> assertThat(isAdjacent(seats)).as("%s adjacent", seats).isTrue());
            softly.assertThat(blocks.size()).as("rows of 20 split exactly into blocks of 4 - all should sell")
                    .isEqualTo(ROWS * SEATS_PER_ROW / GROUP_SIZE);
            softly.assertThat(Race.failures(outcomes)).as("unexpected errors").isZero();
        });
    }

    private static boolean isAdjacent(List<String> labels) {
        var seats = labels.stream().map(SeatLabel::parse).toList();
        for (int i = 1; i < seats.size(); i++) {
            var prev = seats.get(i - 1);
            var cur = seats.get(i);
            if (!prev.row().equals(cur.row()) || prev.number() + 1 != cur.number()) {
                return false;
            }
        }
        return true;
    }
}
