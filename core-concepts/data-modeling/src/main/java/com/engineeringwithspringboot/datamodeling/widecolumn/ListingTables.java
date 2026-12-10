package com.engineeringwithspringboot.datamodeling.widecolumn;

import java.util.List;

/** Episode 7: listings in Cassandra, and the two pages the marketplace shows. */
public interface ListingTables {

    void addAll(List<Listing> listings);

    /** A seller's newest listings. */
    List<Listing> shopPage(long sellerId, int limit);

    /** The newest listings in a category, from any seller. */
    List<Listing> newestInCategory(String category, int limit);
}
