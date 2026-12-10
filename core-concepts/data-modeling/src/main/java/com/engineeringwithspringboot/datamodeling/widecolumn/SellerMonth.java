package com.engineeringwithspringboot.datamodeling.widecolumn;

import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ✅ The month joins the partition key: {@code ((seller_id, month), created_at, id)}. A partition holds at most one
 * month of one seller, however long the seller keeps posting. The page reads the current month first and steps
 * back a month only while it still needs rows, so a busy seller's page is one partition and a quiet one's a few.
 */
@Component("seller-month")
class SellerMonth implements ShopPartitions {

    /** How far back a page looks for listings: a year of months, then it stops. */
    static final int MONTHS_BACK = 12;

    private final Cql cql;

    SellerMonth(Cql cql) {
        this.cql = cql;
    }

    @Override
    public void addAll(List<Listing> listings) {
        cql.executeAll(listings.stream().map(l -> SimpleStatement.newInstance(
                "INSERT INTO seller_month.listings (seller_id, month, created_at, id, title) VALUES (?, ?, ?, ?, ?)",
                l.sellerId(), month(YearMonth.from(l.createdAt().atOffset(ZoneOffset.UTC))), l.createdAt(), l.id(),
                l.title())).toList());
    }

    @Override
    public List<Listing> shopPage(long sellerId, int limit, YearMonth current) {
        var page = new ArrayList<Listing>();
        for (int back = 0; back < MONTHS_BACK && page.size() < limit; back++) {
            cql.execute(SimpleStatement.newInstance(
                    "SELECT id, seller_id, title, created_at FROM seller_month.listings WHERE seller_id = ? AND month = ? LIMIT ?",
                    sellerId, month(current.minusMonths(back)), limit - page.size()))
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
