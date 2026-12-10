package com.engineeringwithspringboot.datamodeling.integrity;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 2's price tag: a foreign key is checked on every write. Each review row has two (its listing, its
 * author), so inserting 1,000 reviews makes Postgres look up 1,000 listings and 1,000 users by primary key.
 */
@DataModelingTest
class ForeignKeyCostTest {

    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired Map<String, Integrity> options;

    @Test
    void everyReviewCostsOneIndexLookupPerForeignKey() {
        var constraints = options.get("db-constraints");
        long seller = constraints.createUser("Seller");
        long buyer = constraints.createUser("Buyer");
        long listing = constraints.createListing(seller, "Desk", 20_000);

        var lookups = new TransactionTemplate(transactions).execute(status -> {
            var before = indexScans();
            jdbc.sql("""
                    INSERT INTO db_constraints.reviews (listing_id, author_id, body)
                    SELECT ?, ?, 'Review ' || n FROM generate_series(1, 1000) AS n
                    """).params(listing, buyer).update();
            var after = indexScans();
            return Map.of("listings", after.get("listings") - before.get("listings"),
                    "users", after.get("users") - before.get("users"));
        });

        assertThat(lookups).as("primary-key lookups made by the foreign-key checks of 1,000 inserted reviews")
                .isEqualTo(Map.of("listings", 1_000L, "users", 1_000L));
    }

    private Map<String, Long> indexScans() {
        return jdbc.sql("""
                SELECT relname, idx_scan FROM pg_stat_xact_user_tables
                WHERE schemaname = 'db_constraints' AND relname IN ('listings', 'users')
                """).query((rs, n) -> Map.entry(rs.getString(1), rs.getLong(2))).list().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
