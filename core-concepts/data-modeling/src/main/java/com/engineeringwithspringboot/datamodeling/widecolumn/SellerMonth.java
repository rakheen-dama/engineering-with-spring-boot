package com.engineeringwithspringboot.datamodeling.widecolumn;

import com.datastax.oss.driver.api.core.cql.BatchStatement;
import com.datastax.oss.driver.api.core.cql.DefaultBatchType;
import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * ✅ The month joins the partition key: {@code ((seller_id, month), created_at, id)}. A partition holds at most one
 * month of one seller, however long the seller keeps posting. A small table records which months each seller has
 * listings in. The page reads that, then the newest of those months, and steps back to the next one only while it
 * still needs rows: a busy seller's page is two partitions (the months and this month), and a seller who went
 * quiet years ago still gets a page, without reading every empty month in between.
 */
@Component("seller-month")
class SellerMonth implements ShopPartitions {

    private final Cql cql;

    SellerMonth(Cql cql) {
        this.cql = cql;
    }

    @Override
    public void addAll(List<Listing> listings) {
        // The listing and its month in the seller's index go in one logged batch, so the page never misses a month.
        cql.executeAll(listings.stream().map(l -> {
            int month = month(YearMonth.from(l.createdAt().atOffset(ZoneOffset.UTC)));
            return BatchStatement.newInstance(DefaultBatchType.LOGGED,
                    SimpleStatement.newInstance("INSERT INTO seller_month.listings (seller_id, month, created_at, id, title)"
                            + " VALUES (?, ?, ?, ?, ?)", l.sellerId(), month, l.createdAt(), l.id(), l.title()),
                    SimpleStatement.newInstance("UPDATE seller_month.seller_months SET months = months + ? WHERE seller_id = ?",
                            Set.of(month), l.sellerId()));
        }).toList());
    }

    @Override
    public List<Listing> shopPage(long sellerId, int limit, YearMonth current) {
        var index = cql.execute(SimpleStatement.newInstance(
                "SELECT months FROM seller_month.seller_months WHERE seller_id = ?", sellerId)).one();
        if (index == null) return List.of();
        var months = index.getSet("months", Integer.class).stream()
                .filter(m -> m <= month(current)).sorted(Comparator.reverseOrder()).toList();
        var page = new ArrayList<Listing>();
        for (int i = 0; i < months.size() && page.size() < limit; i++) {
            cql.execute(SimpleStatement.newInstance(
                    "SELECT id, seller_id, title, created_at FROM seller_month.listings WHERE seller_id = ? AND month = ? LIMIT ?",
                    sellerId, months.get(i), limit - page.size()))
                    .forEach(row -> page.add(Listing.from(row)));
        }
        return page;
    }

    @Override
    public List<Long> rowsPerPartition(long sellerId, YearMonth first, YearMonth last) {
        var counts = new ArrayList<Long>();
        for (var month = first; !month.isAfter(last); month = month.plusMonths(1)) {
            counts.add(cql.execute(SimpleStatement.newInstance(
                    "SELECT count(*) FROM seller_month.listings WHERE seller_id = ? AND month = ?",
                    sellerId, month(month))).one().getLong(0));
        }
        return counts;
    }

    /** 2026-12 as 202612. */
    static int month(YearMonth month) {
        return month.getYear() * 100 + month.getMonthValue();
    }
}
