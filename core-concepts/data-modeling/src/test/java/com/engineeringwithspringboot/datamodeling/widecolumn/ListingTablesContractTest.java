package com.engineeringwithspringboot.datamodeling.widecolumn;

import static org.assertj.core.api.Assertions.assertThat;

import com.datastax.oss.driver.api.core.CqlSession;
import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7: 200 sellers with 50 listings each, in 10 categories (10,000 listings). The shop page (a seller's 20
 * newest) and the category page (a category's 20 newest) are each answered by <b>one single-partition query that
 * reads at most 21 rows</b>, with no scan, as Cassandra's own trace reports.
 */
@DataModelingTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class ListingTablesContractTest {

    static final int SELLERS = 200, PER_SELLER = 50, CATEGORIES = 10, PAGE = 20;

    @Autowired Map<String, ListingTables> options;
    @Autowired Cql cql;
    @Autowired CqlSession session;

    final List<Listing> listings = new ArrayList<>();
    long firstSeller;
    String category;

    protected abstract String strategy();

    @BeforeAll
    void tenThousandListings() {
        var random = new Random(23);
        firstSeller = 1 + random.nextInt(1_000_000) * 1_000L;
        String run = Long.toString(firstSeller);
        long id = firstSeller * 100;
        for (long seller = firstSeller; seller < firstSeller + SELLERS; seller++) {
            for (int i = 0; i < PER_SELLER; i++) {
                listings.add(new Listing(id++, seller, "category-" + run + "-" + random.nextInt(CATEGORIES),
                        "Listing " + id, Instant.parse("2026-01-01T00:00:00Z").plusSeconds(random.nextInt(30_000_000))));
            }
        }
        category = listings.getFirst().category();
        options.get(strategy()).addAll(listings);
    }

    @Test
    void theShopPageReadsOnePartitionAndOnlyThePage() {
        long seller = firstSeller + 42;

        var page = cql.traced(() -> options.get(strategy()).shopPage(seller, PAGE));
        var trace = Trace.of(session, page.executions());

        assertThat(page.result()).as("the page").isEqualTo(expected(l -> l.sellerId() == seller));
        assertReadsOnePartition(trace);
    }

    @Test
    void theCategoryPageReadsOnePartitionAndOnlyThePage() {
        var page = cql.traced(() -> options.get(strategy()).newestInCategory(category, PAGE));
        var trace = Trace.of(session, page.executions());

        assertThat(page.result()).as("the page").isEqualTo(expected(l -> l.category().equals(category)));
        assertReadsOnePartition(trace);
    }

    private void assertReadsOnePartition(Trace trace) {
        assertThat(trace.scans()).as("scans (%s)", trace).isZero();
        assertThat(trace.singlePartitionQueries()).as("single-partition queries (%s)", trace).isEqualTo(1);
        assertThat(trace.rowsRead()).as("rows read for a page of %d (%s)", PAGE, trace).isLessThanOrEqualTo(PAGE + 1);
    }

    private List<Listing> expected(Predicate<Listing> matches) {
        return listings.stream().filter(matches).sorted(Listing.NEWEST_FIRST).limit(PAGE).toList();
    }
}
