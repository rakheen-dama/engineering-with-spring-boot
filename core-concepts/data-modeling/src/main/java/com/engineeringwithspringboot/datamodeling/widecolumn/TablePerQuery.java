package com.engineeringwithspringboot.datamodeling.widecolumn;

import com.datastax.oss.driver.api.core.cql.BatchStatement;
import com.datastax.oss.driver.api.core.cql.DefaultBatchType;
import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ✅ One table per query. Each is partitioned by what its query asks for (the seller, the category) and clustered
 * newest first, so each page is one partition read from the top. The price: every listing is written twice, in a
 * logged batch so both tables get it. Episode 4 argued against copies; here the copy is the design.
 */
@Component("table-per-query")
class TablePerQuery implements ListingTables {

    private final Cql cql;

    TablePerQuery(Cql cql) {
        this.cql = cql;
    }

    @Override
    public void addAll(List<Listing> listings) {
        cql.executeAll(listings.stream().map(l -> BatchStatement.newInstance(DefaultBatchType.LOGGED,
                SimpleStatement.newInstance("INSERT INTO table_per_query.listings_by_seller"
                        + " (seller_id, created_at, id, category, title) VALUES (?, ?, ?, ?, ?)",
                        l.sellerId(), l.createdAt(), l.id(), l.category(), l.title()),
                SimpleStatement.newInstance("INSERT INTO table_per_query.listings_by_category"
                        + " (category, created_at, id, seller_id, title) VALUES (?, ?, ?, ?, ?)",
                        l.category(), l.createdAt(), l.id(), l.sellerId(), l.title()))).toList());
    }

    @Override
    public List<Listing> shopPage(long sellerId, int limit) {
        return cql.execute(SimpleStatement.newInstance(
                "SELECT id, seller_id, category, title, created_at FROM table_per_query.listings_by_seller"
                        + " WHERE seller_id = ? LIMIT ?", sellerId, limit)).all().stream().map(Listing::from).toList();
    }

    @Override
    public List<Listing> newestInCategory(String category, int limit) {
        return cql.execute(SimpleStatement.newInstance(
                "SELECT id, seller_id, category, title, created_at FROM table_per_query.listings_by_category"
                        + " WHERE category = ? LIMIT ?", category, limit)).all().stream().map(Listing::from).toList();
    }
}
