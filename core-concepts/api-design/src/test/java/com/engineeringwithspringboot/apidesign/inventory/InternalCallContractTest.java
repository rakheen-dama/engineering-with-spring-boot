package com.engineeringwithspringboot.apidesign.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.support.ByteProxy;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 4: the booking service checks 1,000 seats with the inventory service many times a second, so the
 * internal call has a budget: at most {@value #BUDGET} bytes on the wire per check, both directions, headers and
 * framing included, over 100 checks on one kept-alive connection. Counted at the socket by a {@link ByteProxy}.
 */
@ApiDesignTest
public abstract class InternalCallContractTest {

    static final long EVENT = 2;
    static final int SEATS = 1_000;
    static final int CHECKS = 100;
    static final long BUDGET = 16 * 1024;

    @Autowired Map<String, SeatChecker> checkers;
    @Autowired Seats seats;
    @Autowired JdbcClient jdbc;
    @Autowired @Qualifier("httpInventoryProxy") ByteProxy http;
    @Autowired @Qualifier("grpcInventoryProxy") ByteProxy grpc;

    protected abstract String strategy();

    List<Long> thousandSeats() {
        return jdbc.sql("SELECT id FROM tickets WHERE event_id = ? ORDER BY id LIMIT ?").params(EVENT, SEATS)
                .query(Long.class).list();
    }

    @Test
    void answersLikeTheInventoryItself() {
        var ids = thousandSeats();

        assertThat(checkers.get(strategy()).check(EVENT, ids)).isEqualTo(seats.check(EVENT, ids));
    }

    @Test
    void aCheckOfAThousandSeatsStaysWithinTheWireBudget() {
        var checker = checkers.get(strategy());
        var ids = thousandSeats();
        checker.check(EVENT, ids);   // connect first: the budget is for steady state, not the handshake
        http.reset();
        grpc.reset();

        for (int i = 0; i < CHECKS; i++) checker.check(EVENT, ids);

        long perCheck = (http.bytes() + grpc.bytes()) / CHECKS;
        assertThat(perCheck).as("bytes per check (HTTP sent %,d received %,d; gRPC sent %,d received %,d; %d new connections)",
                        http.sent(), http.received(), grpc.sent(), grpc.received(), http.connections() + grpc.connections())
                .isLessThanOrEqualTo(BUDGET);
    }
}
