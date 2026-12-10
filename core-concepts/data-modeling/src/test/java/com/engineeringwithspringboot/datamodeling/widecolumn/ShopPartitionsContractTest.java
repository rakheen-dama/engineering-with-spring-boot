package com.engineeringwithspringboot.datamodeling.widecolumn;

import static org.assertj.core.api.Assertions.assertThat;

import com.datastax.oss.driver.api.core.CqlSession;
import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7b: one seller posts 120,000 listings between 1 January and 10 December 2026 (a reseller's bot).
 * <ul>
 *   <li>No partition holds more than <b>20,000 rows</b>, as Cassandra counts them.</li>
 *   <li>The shop page (the seller's 20 newest) still reads at most <b>2 partitions</b> and is the right 20.</li>
 * </ul>
 * The bound is scaled down so the test runs in seconds; the README gives Cassandra's own guidance.
 */
@DataModelingTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class ShopPartitionsContractTest {

    static final int LISTINGS = 120_000, BOUND = 20_000, PAGE = 20;
    static final Instant START = Instant.parse("2026-01-01T00:00:00Z"), NOW = Instant.parse("2026-12-10T12:00:00Z");
    static final YearMonth FIRST = YearMonth.of(2026, 1), CURRENT = YearMonth.of(2026, 12);

    @Autowired Map<String, ShopPartitions> options;
    @Autowired Cql cql;
    @Autowired CqlSession session;

    final List<Listing> listings = new ArrayList<>();
    long seller;

    protected abstract String strategy();

    @BeforeAll
    void aSellerWhoNeverStops() {
        var random = new Random(29);
        seller = 1 + random.nextInt(1_000_000);
        long span = Duration.between(START, NOW).toSeconds();
        for (int i = 0; i < LISTINGS; i++) {
            long id = seller * 1_000_000 + i;
            listings.add(new Listing(id, seller, null, "Listing " + id, START.plusSeconds(span * i / LISTINGS)));
        }
        options.get(strategy()).addAll(listings);
    }

    @Test
    void noPartitionHoldsMoreThanTheBound() {
        var rows = options.get(strategy()).rowsPerPartition(seller, FIRST, CURRENT);

        assertThat(rows.stream().mapToLong(Long::longValue).sum()).as("rows in all partitions").isEqualTo(LISTINGS);
        assertThat(Collections.max(rows)).as("rows in the largest of %d partitions %s", rows.size(), rows)
                .isLessThanOrEqualTo(BOUND);
    }

    @Test
    void theShopPageStillReadsAtMostTwoPartitions() {
        var page = cql.traced(() -> options.get(strategy()).shopPage(seller, PAGE, CURRENT));
        var trace = Trace.of(session, page.executions());

        assertThat(page.result()).as("the page")
                .isEqualTo(listings.stream().sorted(Listing.NEWEST_FIRST).limit(PAGE).toList());
        assertThat(trace.scans()).as("scans (%s)", trace).isZero();
        assertThat(trace.singlePartitionQueries()).as("partitions read (%s)", trace).isLessThanOrEqualTo(2);
    }
}
