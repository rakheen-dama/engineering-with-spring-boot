package com.engineeringwithspringboot.datamodeling.integrity;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import com.engineeringwithspringboot.datamodeling.integrity.Integrity.Outcome;
import com.engineeringwithspringboot.datamodeling.support.HeldGate;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 2: the data stays valid whoever writes and however requests interleave.
 * <ul>
 *   <li>50 concurrent "favourite" clicks by one user on one listing leave <b>exactly 1</b> favourite;</li>
 *   <li>a review written while its listing is deleted leaves <b>0</b> reviews of listings that don't exist;</li>
 *   <li>an import job writing straight to the table can't add a listing with a price of 0 or less, or one whose
 *   seller doesn't exist: <b>0</b> invalid listings.</li>
 * </ul>
 * The races use {@link HeldGate}: every request waits just before its write, so each one has passed its checks
 * before any has written. That is the worst interleaving, made to happen on every run.
 */
@DataModelingTest
public abstract class IntegrityContractTest {

    @Autowired Map<String, Integrity> options;
    @Autowired HeldGate gate;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    Integrity option() {
        return options.get(strategy());
    }

    @AfterEach
    void openTheGate() {
        gate.disarm();
    }

    @Test
    void fiftyConcurrentClicksLeaveOneFavourite() throws Exception {
        long seller = option().createUser("Seller");
        long buyer = option().createUser("Buyer");
        long listing = option().createListing(seller, "Lamp", 4_500);
        var hold = gate.hold("favourite", 50);
        var start = new CountDownLatch(1);
        var results = new ArrayList<Future<Outcome>>();

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 50; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return option().favourite(buyer, listing);
                }));
            }
            start.countDown();
            hold.awaitArrivals();
            hold.open();
        }

        long rows = jdbc.sql("SELECT count(*) FROM " + option().schema() + ".favourites WHERE user_id = ? AND listing_id = ?")
                .params(buyer, listing).query(Long.class).single();
        long added = results.stream().filter(f -> f.resultNow() == Outcome.ADDED).count();
        assertThat(rows).as("favourite rows after 50 concurrent clicks (%d answered ADDED)", added).isEqualTo(1);
    }

    @Test
    void aReviewWrittenWhileItsListingIsDeletedLeavesNoOrphan() throws Exception {
        long seller = option().createUser("Seller");
        long buyer = option().createUser("Buyer");
        long listing = option().createListing(seller, "Chair", 12_000);
        var hold = gate.hold("review", 1);

        Outcome outcome;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var review = pool.submit(() -> option().review(listing, buyer, "Comfy"));
            hold.awaitArrivals();           // the review has passed its checks and is about to write
            option().deleteListing(listing);
            hold.open();
            outcome = review.get();
        }

        long orphans = jdbc.sql("""
                SELECT count(*) FROM %1$s.reviews r
                WHERE NOT EXISTS (SELECT 1 FROM %1$s.listings l WHERE l.id = r.listing_id)
                """.formatted(option().schema())).query(Long.class).single();
        assertThat(orphans).as("reviews of listings that no longer exist (the review was %s)", outcome).isZero();
    }

    @Test
    void anImportJobCannotAddInvalidListings() {
        long seller = option().createUser("Seller");
        // Another team's nightly import writes plain SQL to the same table. It never calls this class.
        var imports = new String[][]{
                {"price of zero or less", "INSERT INTO %s.listings (seller_id, title, price_cents) VALUES (" + seller + ", 'Free lamp', -500)"},
                {"seller that doesn't exist", "INSERT INTO %s.listings (seller_id, title, price_cents) VALUES (-1, 'Ghost lamp', 900)"},
        };
        var accepted = new ArrayList<String>();
        for (var row : imports) {
            try {
                jdbc.sql(row[1].formatted(option().schema())).update();
                accepted.add(row[0]);
            } catch (DataIntegrityViolationException refused) {
                // what should happen (a typo in the SQL would be a BadSqlGrammarException and fail the test)
            }
        }
        assertThat(accepted).as("invalid listings the import job could add").isEmpty();
    }
}
