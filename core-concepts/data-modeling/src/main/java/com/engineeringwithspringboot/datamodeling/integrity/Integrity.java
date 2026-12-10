package com.engineeringwithspringboot.datamodeling.integrity;

/**
 * Episode 2: users, listings, favourites (many-to-many) and reviews, kept valid either by checks in Java
 * ({@code app-checks}) or by constraints in the schema ({@code db-constraints}).
 */
public interface Integrity {

    long createUser(String name);

    /** Refuses a price of zero or less, or a seller that does not exist ({@link Refused}). */
    long createListing(long sellerId, String title, int priceCents);

    Outcome favourite(long userId, long listingId);

    Outcome review(long listingId, long authorId, String body);

    /** Removes the listing with its favourites and reviews. */
    void deleteListing(long listingId);

    String schema();

    enum Outcome { ADDED, ALREADY_THERE, REFUSED }

    final class Refused extends RuntimeException {
        public Refused(String message) {
            super(message);
        }
    }
}
