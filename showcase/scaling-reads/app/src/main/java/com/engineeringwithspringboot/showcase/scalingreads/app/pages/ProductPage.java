package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import com.engineeringwithspringboot.showcase.scalingreads.app.reviews.Review;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Everything on a product's page, as it was at one moment: that of {@code version}. This is what Redis keeps
 * ({@link Copies#FIELD}), so a change to it that an older release can't read needs a new field name.
 *
 * @param rating  the average of all reviews, 0 without any
 * @param newest  the newest {@value #NEWEST} reviews, newest first
 * @param builtBy the instance that read it from Postgres
 */
public record ProductPage(long id, String sku, String name, String description, BigDecimal price, String category,
                          BigDecimal rating, int reviews, long version, List<Review> newest, String builtBy,
                          Instant builtAt) {

    static final int NEWEST = 5;
}
