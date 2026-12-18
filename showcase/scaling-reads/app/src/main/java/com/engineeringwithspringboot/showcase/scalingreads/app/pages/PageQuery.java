package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import com.engineeringwithspringboot.showcase.scalingreads.app.ThistlewickProperties;
import com.engineeringwithspringboot.showcase.scalingreads.app.reviews.Review;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads a whole product page with one statement. One statement sees one moment, so the version and everything it stands
 * for belong together. It reads 7 rows at most (the product, its summary, the newest 5 reviews), however many reviews
 * there are.
 */
@Component
public class PageQuery {

    /** The comment names the statement in {@code pg_stat_statements}, where QA counts its calls. */
    static final String SQL = """
            SELECT /* product-page */ p.id, p.sku, s.name, p.description, s.price, s.category_name, s.avg_rating,
                   s.review_count, s.version, r.id AS review_id, r.shopper, r.rating, r.comment, r.created_at, r.edited_at
            FROM product_summaries s
            JOIN products p ON p.id = s.product_id
            LEFT JOIN LATERAL (SELECT * FROM reviews WHERE product_id = s.product_id ORDER BY id DESC LIMIT 5) r ON true
            WHERE s.product_id = :id
            ORDER BY r.id DESC""";

    private final JdbcClient jdbc;
    private final String instance;

    PageQuery(JdbcClient jdbc, ThistlewickProperties properties) {
        this.jdbc = jdbc;
        this.instance = properties.instance();
    }

    String instance() {
        return instance;
    }

    Optional<ProductPage> read(long id) {
        return jdbc.sql(SQL).param("id", id).query((ResultSet rows) -> {
            if (!rows.next()) {
                return Optional.empty();
            }
            var newest = new ArrayList<Review>(ProductPage.NEWEST);
            var page = new ProductPage(rows.getLong("id"), rows.getString("sku"), rows.getString("name"),
                    rows.getString("description"), rows.getBigDecimal("price"), rows.getString("category_name"),
                    rows.getBigDecimal("avg_rating"), rows.getInt("review_count"), rows.getLong("version"), newest,
                    instance, Instant.now());
            do {
                if (rows.getLong("review_id") != 0) {
                    newest.add(new Review(rows.getLong("review_id"), rows.getString("shopper"), rows.getInt("rating"),
                            rows.getString("comment"), time(rows, "created_at"), time(rows, "edited_at")));
                }
            } while (rows.next());
            return Optional.of(page);
        });
    }

    private static Instant time(ResultSet row, String column) throws SQLException {
        var at = row.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }
}
