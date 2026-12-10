package com.engineeringwithspringboot.datamodeling.documents;

import java.util.List;

/** Episode 5: reviews embedded in the listing's document, or referenced from a table of their own. */
public interface ListingReviews {

    long createListing(String title);

    /** An unknown listing is {@link com.engineeringwithspringboot.datamodeling.web.NotFound}. */
    void addReview(long listingId, Review review);

    /** A bulk import in one statement, used to give a listing its history. */
    void importReviews(long listingId, List<Review> reviews);

    int count(long listingId);

    List<Review> newest(long listingId, int limit);

    String schema();

    record Review(String author, int rating, String body) {

        public Review {
            if (author == null || author.isBlank()) throw new IllegalArgumentException("author is required");
            if (body == null || body.isBlank()) throw new IllegalArgumentException("body is required");
            if (rating < 1 || rating > 5) throw new IllegalArgumentException("rating must be 1 to 5, was " + rating);
        }
    }
}
