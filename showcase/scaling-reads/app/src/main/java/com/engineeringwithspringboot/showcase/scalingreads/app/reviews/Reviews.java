package com.engineeringwithspringboot.showcase.scalingreads.app.reviews;

import com.engineeringwithspringboot.showcase.scalingreads.app.changes.Changes;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.DatabaseTurns;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reviews of a product: one per shopper, which can be changed. So sending one twice (the answer was lost) counts nothing
 * twice. Count and sum in the product's summary change with the review, in one transaction: nobody ever counts them all.
 */
@Component
public class Reviews {

    /** @param isNew false: it replaced the shopper's earlier one */
    public record Written(Review review, boolean isNew, BigDecimal rating, int reviews) {
    }

    private record Figures(BigDecimal rating, int reviews) {
    }

    private final JdbcClient jdbc;
    private final Changes changes;
    private final DatabaseTurns database;

    Reviews(JdbcClient jdbc, Changes changes, DatabaseTurns database) {
        this.jdbc = jdbc;
        this.changes = changes;
        this.database = database;
    }

    public Changes.Saved<Written> write(long product, String shopper, int rating, String comment) {
        return changes.of(product, () -> {
            var before = jdbc.sql("SELECT rating FROM reviews WHERE product_id = :product AND shopper = :shopper")
                    .param("product", product).param("shopper", shopper).query(Integer.class).optional();
            var review = jdbc.sql("""
                    INSERT INTO reviews (product_id, shopper, rating, comment) VALUES (:product, :shopper, :rating, :comment)
                    ON CONFLICT (product_id, shopper) DO UPDATE
                    SET rating = EXCLUDED.rating, comment = EXCLUDED.comment, edited_at = now() RETURNING *""")
                    .param("product", product).param("shopper", shopper).param("rating", rating).param("comment", comment)
                    .query(Reviews::review).single();
            var now = jdbc.sql("""
                    UPDATE product_summaries SET rating_sum = rating_sum + :more, review_count = review_count + :one
                    WHERE product_id = :product RETURNING avg_rating, review_count""")
                    .param("more", rating - before.orElse(0)).param("one", before.isPresent() ? 0 : 1).param("product", product)
                    .query((row, i) -> new Figures(row.getBigDecimal("avg_rating"), row.getInt("review_count"))).single();
            return new Written(review, before.isEmpty(), now.rating(), now.reviews());
        });
    }

    /** The reviews written before this one, newest first. */
    public List<Review> older(long product, long before, int limit) {
        return database.read(() -> jdbc.sql("""
                SELECT * FROM reviews WHERE product_id = :product AND id < :before ORDER BY id DESC LIMIT :limit""")
                .param("product", product).param("before", before).param("limit", limit).query(Reviews::review).list());
    }

    public Optional<Review> of(long product, String shopper) {
        return database.read(() -> jdbc.sql("SELECT * FROM reviews WHERE product_id = :product AND shopper = :shopper")
                .param("product", product).param("shopper", shopper).query(Reviews::review).optional());
    }

    private static Review review(ResultSet row, int i) throws SQLException {
        var edited = row.getObject("edited_at", OffsetDateTime.class);
        return new Review(row.getLong("id"), row.getString("shopper"), row.getInt("rating"), row.getString("comment"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(), edited == null ? null : edited.toInstant());
    }
}
