package com.engineeringwithspringboot.datamodeling.widecolumn;

import java.time.YearMonth;
import java.util.List;

/** Episode 7b: the shop table of episode 7, and one seller who never stops posting. */
public interface ShopPartitions {

    void addAll(List<Listing> listings);

    /** The seller's newest listings, as of {@code current} (the month the shop is viewed in). */
    List<Listing> shopPage(long sellerId, int limit, YearMonth current);

    /** How many rows each of the seller's partitions holds, counted by Cassandra, for listings from {@code first} to {@code last}. */
    List<Long> rowsPerPartition(long sellerId, YearMonth first, YearMonth last);
}
