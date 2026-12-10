package com.engineeringwithspringboot.datamodeling.widecolumn;

import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import java.time.YearMonth;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 7's shop table: one partition per seller. Every listing a seller ever posts goes into the same
 * partition, so a seller who posts all day grows one partition without end. A partition lives on one node (and its
 * replicas), and is compacted, repaired and read as a unit, so its size has no ceiling here except the data.
 */
@Component("seller-partition")
class SellerPartition implements ShopPartitions {

    private final Cql cql;

    SellerPartition(Cql cql) {
        this.cql = cql;
    }

    @Override
    public void addAll(List<Listing> listings) {
        cql.executeAll(listings.stream().map(l -> SimpleStatement.newInstance(
                "INSERT INTO seller_partition.listings (seller_id, created_at, id, title) VALUES (?, ?, ?, ?)",
                l.sellerId(), l.createdAt(), l.id(), l.title())).toList());
    }

    @Override
    public List<Listing> shopPage(long sellerId, int limit, YearMonth current) {
        return cql.execute(SimpleStatement.newInstance(
                "SELECT id, seller_id, title, created_at FROM seller_partition.listings WHERE seller_id = ? LIMIT ?",
                sellerId, limit)).all().stream().map(Listing::from).toList();
    }

    @Override
    public List<Long> rowsPerPartition(long sellerId, YearMonth first, YearMonth last) {
        return List.of(cql.execute(SimpleStatement.newInstance(
                "SELECT count(*) FROM seller_partition.listings WHERE seller_id = ?", sellerId)).one().getLong(0));
    }
}
