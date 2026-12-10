package com.engineeringwithspringboot.datamodeling.widecolumn;

import com.datastax.oss.driver.api.core.cql.Row;
import java.time.Instant;
import java.util.Comparator;

/** A listing in the Cassandra episodes. Pages show the newest first; the id breaks ties. */
public record Listing(long id, long sellerId, String category, String title, Instant createdAt) {

    public static final Comparator<Listing> NEWEST_FIRST =
            Comparator.comparing(Listing::createdAt).thenComparingLong(Listing::id).reversed();

    static Listing from(Row row) {
        return new Listing(row.getLong("id"), row.getLong("seller_id"),
                row.getColumnDefinitions().contains("category") ? row.getString("category") : null,
                row.getString("title"), row.getInstant("created_at"));
    }
}
