package com.engineeringwithspringboot.datamodeling.documents;

import java.util.List;
import com.engineeringwithspringboot.datamodeling.web.NotFound;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * ❌ The reviews are an array inside the listing's document. Reading a listing with its reviews is one row, no
 * join. But adding a review writes a new version of the whole document: Postgres never changes a row in place,
 * and a JSONB value is stored (and TOASTed) as one piece. The 1,001st review rewrites the other 1,000.
 */
@Component("embedded")
class Embedded implements ListingReviews {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;

    Embedded(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long createListing(String title) {
        return jdbc.sql("INSERT INTO embedded.listings (title) VALUES (?) RETURNING id").param(title)
                .query(Long.class).single();
    }

    @Override
    public void addReview(long listingId, Review review) {
        int updated = jdbc.sql("""
                UPDATE embedded.listings
                SET reviews = reviews || jsonb_build_array(jsonb_build_object('author', ?, 'rating', ?, 'body', ?))
                WHERE id = ?
                """).params(review.author(), review.rating(), review.body(), listingId).update();
        if (updated == 0) throw new NotFound("no listing " + listingId);
    }

    @Override
    public void importReviews(long listingId, List<Review> reviews) {
        int updated = jdbc.sql("UPDATE embedded.listings SET reviews = reviews || ?::jsonb WHERE id = ?")
                .params(JSON.writeValueAsString(reviews), listingId).update();
        if (updated == 0) throw new NotFound("no listing " + listingId);
    }

    @Override
    public int count(long listingId) {
        return jdbc.sql("SELECT jsonb_array_length(reviews) FROM embedded.listings WHERE id = ?").param(listingId)
                .query(Integer.class).single();
    }

    @Override
    public List<Review> newest(long listingId, int limit) {
        return jdbc.sql("""
                SELECT r.value ->> 'author' AS author, (r.value ->> 'rating')::int AS rating, r.value ->> 'body' AS body
                FROM embedded.listings l, jsonb_array_elements(l.reviews) WITH ORDINALITY AS r (value, n)
                WHERE l.id = ? ORDER BY r.n DESC LIMIT ?
                """).params(listingId, limit).query(Review.class).list();
    }

    @Override
    public String schema() {
        return "embedded";
    }
}
