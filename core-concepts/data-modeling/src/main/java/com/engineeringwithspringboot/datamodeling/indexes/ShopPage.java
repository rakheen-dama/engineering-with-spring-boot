package com.engineeringwithspringboot.datamodeling.indexes;

import com.engineeringwithspringboot.datamodeling.db.Query;
import java.time.OffsetDateTime;

/**
 * Episode 3: one endpoint, one query, three tables that differ only in their indexes (see V3__indexes.sql).
 * The options are the indexes; the SQL is the same for all three.
 */
public interface ShopPage {

    String schema();

    default Query newest(long sellerId, int limit) {
        return Query.of("SELECT id, seller_id, title, price_cents, created_at FROM " + schema() + ".listings"
                + " WHERE seller_id = ? ORDER BY created_at DESC LIMIT ?", sellerId, limit);
    }

    record Listing(long id, long sellerId, String title, int priceCents, OffsetDateTime createdAt) {
    }
}
