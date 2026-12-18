package com.engineeringwithspringboot.showcase.scalingreads.app.reviews;

import java.time.Instant;

/** One shopper's opinion of one product. {@code editedAt} is null until it is changed. */
public record Review(long id, String shopper, int rating, String comment, Instant createdAt, Instant editedAt) {
}
