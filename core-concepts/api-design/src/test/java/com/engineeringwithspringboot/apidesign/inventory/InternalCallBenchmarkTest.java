package com.engineeringwithspringboot.apidesign.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.support.ByteProxy;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

@ApiDesignTest
class InternalCallBenchmarkTest {

    @Autowired Map<String, SeatChecker> checkers;
    @Autowired Seats seats;
    @Autowired JdbcClient jdbc;
    @Autowired @Qualifier("httpInventoryProxy") ByteProxy http;
    @Autowired @Qualifier("grpcInventoryProxy") ByteProxy grpc;

    List<Long> thousandSeats() {
        return jdbc.sql("SELECT id FROM tickets WHERE event_id = 2 ORDER BY id LIMIT 1000").query(Long.class).list();
    }

    /** The harness runs, and gRPC moves fewer bytes than JSON. No timing is asserted. */
    @Test
    void harnessRuns() {
        var results = InternalCallBenchmark.run(checkers, http, grpc, 2, thousandSeats(), 5, 20);

        assertThat(results.get("grpc").bytesPerCall()).isLessThan(results.get("rest-json").bytesPerCall());
        assertThat(results.values()).allSatisfy(r -> assertThat(r.p99Micros()).isPositive());
    }

    /** {@code ./gradlew :core-concepts:api-design:benchmark}: the numbers recorded in the README. */
    @Test
    @Tag("benchmark")
    void benchmark() {
        var ids = thousandSeats();
        var results = InternalCallBenchmark.run(checkers, http, grpc, 2, ids, 500, 5_000);

        System.out.printf("%nEpisode 4: one check of %d seats, %s, Java %s%n", ids.size(),
                System.getProperty("os.arch"), Runtime.version());
        System.out.printf("%-10s %14s %10s %10s%n", "strategy", "bytes/check", "p50 µs", "p99 µs");
        results.values().forEach(r -> System.out.printf("%-10s %,14d %,10.0f %,10.0f%n",
                r.strategy(), r.bytesPerCall(), r.p50Micros(), r.p99Micros()));
        System.out.printf("JSON reply gzipped: %,d bytes%n", InternalCallBenchmark.gzippedJsonReply(seats.check(2, ids)));
    }
}
