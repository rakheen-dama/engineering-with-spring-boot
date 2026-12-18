package com.engineeringwithspringboot.showcase.scalingreads.app.catalogue;

import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Copies;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.RedisGate;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.DatabaseTurns;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.NotFound;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Counts a product's reviews, all of them, and compares that with the summary and with every cached copy. The one place
 * that does: for people who want to see that the books agree. A change in the same moment can make them differ.
 */
@Component
public class Books {

    /** @param pendingRefresh the version of an open note, or null: how it normally is */
    public record Check(boolean agrees, List<String> differences, int reviews, BigDecimal rating, BigDecimal price, long version,
                        int reviewsCounted, Long pendingRefresh) {
    }

    private record Row(int reviews, BigDecimal rating, BigDecimal price, long version, int counted, BigDecimal average,
                       BigDecimal productPrice, Long note) {
    }

    private final JdbcClient jdbc;
    private final DatabaseTurns database;
    private final Copies copies;

    Books(JdbcClient jdbc, DatabaseTurns database, Copies copies) {
        this.jdbc = jdbc;
        this.database = database;
        this.copies = copies;
    }

    public Check check(long product) {
        var row = database.read(() -> jdbc.sql("""
                SELECT s.review_count AS reviews, s.avg_rating AS rating, s.price, s.version, r.counted, r.average,
                       p.price AS product_price, n.version AS note
                FROM product_summaries s JOIN products p ON p.id = s.product_id
                LEFT JOIN pending_refreshes n ON n.product_id = s.product_id
                CROSS JOIN LATERAL (SELECT count(*) AS counted, coalesce(round(avg(rating), 2), 0) AS average
                                    FROM reviews WHERE product_id = s.product_id) r
                WHERE s.product_id = :product""").param("product", product).query(Row.class).optional()
                .orElseThrow(() -> new NotFound("no product " + product)));
        var differences = new ArrayList<String>();
        if (row.reviews() != row.counted() || row.rating().compareTo(row.average()) != 0) {
            differences.add("the summary says %d reviews, %s on average; counted: %d, %s".formatted(row.reviews(), row.rating(),
                    row.counted(), row.average()));
        }
        if (row.price().compareTo(row.productPrice()) != 0) {
            differences.add("the summary says %s, the product %s".formatted(row.price(), row.productPrice()));
        }
        try {
            copies.all(product).stream().filter(copy -> copy.version() > 0 && !agrees(copy, row)).forEach(copy ->
                    differences.add("copy %d has version %d, the shop has %d".formatted(copy.copy(), copy.version(), row.version())));
        } catch (RedisGate.Away e) {
            differences.add("Redis is away, its copies can't be compared");
        }
        return new Check(differences.isEmpty(), differences, row.reviews(), row.rating(), row.price(), row.version(),
                row.counted(), row.note());
    }

    private static boolean agrees(Copies.Held copy, Row row) {
        var page = copy.page();
        return copy.version() == row.version() && (page == null || page.version() == row.version()
                && page.reviews() == row.reviews() && page.rating().compareTo(row.rating()) == 0
                && page.price().compareTo(row.price()) == 0);
    }
}
