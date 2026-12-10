package com.engineeringwithspringboot.datamodeling.widecolumn;

import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ❌ The table as SQL would have it: one row per listing, keyed by its id. Cassandra can only find rows by partition
 * key, so asking for a seller's or a category's listings needs {@code ALLOW FILTERING}: a scan of every partition.
 * Cassandra can't sort across partitions either, so the page sorts in Java after reading all the matches.
 */
@Component("sql-shaped")
class SqlShaped implements ListingTables {

    private final Cql cql;

    SqlShaped(Cql cql) {
        this.cql = cql;
    }

    @Override
    public void addAll(List<Listing> listings) {
        cql.executeAll(listings.stream().map(l -> SimpleStatement.newInstance(
                "INSERT INTO sql_shaped.listings (id, seller_id, category, title, created_at) VALUES (?, ?, ?, ?, ?)",
                l.id(), l.sellerId(), l.category(), l.title(), l.createdAt())).toList());
    }

    @Override
    public List<Listing> shopPage(long sellerId, int limit) {
        return newest(SimpleStatement.newInstance(
                "SELECT id, seller_id, category, title, created_at FROM sql_shaped.listings WHERE seller_id = ? ALLOW FILTERING",
                sellerId), limit);
    }

    @Override
    public List<Listing> newestInCategory(String category, int limit) {
        return newest(SimpleStatement.newInstance(
                "SELECT id, seller_id, category, title, created_at FROM sql_shaped.listings WHERE category = ? ALLOW FILTERING",
                category), limit);
    }

    private List<Listing> newest(SimpleStatement statement, int limit) {
        return cql.execute(statement).all().stream().map(Listing::from).sorted(Listing.NEWEST_FIRST).limit(limit).toList();
    }
}
