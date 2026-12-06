package com.engineeringwithspringboot.contention.holds;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.contention.ContentionIntegrationTest;
import com.engineeringwithspringboot.contention.Race;
import com.engineeringwithspringboot.contention.seats.SeatedEvents;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 7: holds are exclusive, expire on their own, and only the holder can confirm. */
@ContentionIntegrationTest
abstract class SeatHoldContractTest {

    static final Duration CHECKOUT = Duration.ofMinutes(10);

    @Autowired
    Map<String, SeatHoldStrategy> strategies;

    @Autowired
    SeatedEvents seatedEvents;

    @Autowired
    JdbcClient jdbc;

    protected abstract String strategy();

    SeatHoldStrategy subject() {
        return strategies.get(strategy());
    }

    long newSeat() {
        long eventId = seatedEvents.create("hold demo", 1, 1).getId();
        return seatedEvents.seatId(eventId, "A1");
    }

    @Test
    void onlyOneOfManyConcurrentBuyersGetsTheHold() throws Exception {
        long seatId = newSeat();

        var outcomes = Race.run(200, i -> subject().hold(seatId, "user-" + i, CHECKOUT));

        assertThat(Race.values(outcomes).stream().filter(Boolean::booleanValue).count()).isEqualTo(1);
        assertThat(Race.failures(outcomes)).isZero();
    }

    @Test
    void anExpiredHoldCanBeTakenOver() throws Exception {
        long seatId = newSeat();

        assertThat(subject().hold(seatId, "alice", Duration.ofMillis(300))).isTrue();
        assertThat(subject().hold(seatId, "bob", CHECKOUT)).as("alice's hold is live").isFalse();

        Thread.sleep(700);

        assertThat(subject().hold(seatId, "bob", CHECKOUT)).as("alice's hold expired").isTrue();
        assertThat(subject().confirm(seatId, "alice")).as("alice can't confirm a lapsed hold").isFalse();
    }

    @Test
    void onlyTheHolderCanConfirm() {
        long seatId = newSeat();
        assertThat(subject().hold(seatId, "alice", CHECKOUT)).isTrue();

        assertThat(subject().confirm(seatId, "bob")).isFalse();
        assertThat(subject().confirm(seatId, "alice")).isTrue();

        assertThat(jdbc.sql("select count(*) from bookings where seat_id = :seatId")
                .param("seatId", seatId).query(Long.class).single()).isEqualTo(1);
        assertThat(subject().hold(seatId, "bob", CHECKOUT)).as("sold seats can't be held").isFalse();
    }
}
