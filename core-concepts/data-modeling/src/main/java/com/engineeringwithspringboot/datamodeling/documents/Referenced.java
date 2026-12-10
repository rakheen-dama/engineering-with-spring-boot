package com.engineeringwithspringboot.datamodeling.documents;

import java.util.List;
import com.engineeringwithspringboot.datamodeling.web.NotFound;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** ✅ One row per review. Adding a review inserts one small row, whatever the listing already has. */
@Component("referenced")
class Referenced implements ListingReviews {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;

    Referenced(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long createListing(String title) {
        return jdbc.sql("INSERT INTO referenced.listings (title) VALUES (?) RETURNING id").param(title)
                .query(Long.class).single();
    }

    @Override
    public void addReview(long listingId, Review review) {
        try {
            jdbc.sql("INSERT INTO referenced.reviews (listing_id, author, rating, body) VALUES (?, ?, ?, ?)")
                    .params(listingId, review.author(), review.rating(), review.body()).update();
        } catch (DataIntegrityViolationException e) {
            throw new NotFound("no listing " + listingId);     // the foreign key refused it
        }
    }

    @Override
    public void importReviews(long listingId, List<Review> reviews) {
        try {
            jdbc.sql("""
                    INSERT INTO referenced.reviews (listing_id, author, rating, body)
                    SELECT ?, author, rating, body FROM jsonb_to_recordset(?::jsonb) AS r (author text, rating smallint, body text)
                    """).params(listingId, JSON.writeValueAsString(reviews)).update();
        } catch (DataIntegrityViolationException e) {
            throw new NotFound("no listing " + listingId);
        }
    }

    @Override
    public int count(long listingId) {
        return jdbc.sql("SELECT count(*) FROM referenced.reviews WHERE listing_id = ?").param(listingId)
                .query(Integer.class).single();
    }

    @Override
    public List<Review> newest(long listingId, int limit) {
        return jdbc.sql("SELECT author, rating, body FROM referenced.reviews WHERE listing_id = ? ORDER BY id DESC LIMIT ?")
                .params(listingId, limit).query(Review.class).list();
    }

    @Override
    public String schema() {
        return "referenced";
    }
}
