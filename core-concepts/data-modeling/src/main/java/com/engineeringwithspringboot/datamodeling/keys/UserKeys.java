package com.engineeringwithspringboot.datamodeling.keys;

/**
 * Episode 1: users, their listings and their reviews, with users identified by email ({@code email-key}) or by
 * a generated id ({@code surrogate-key}). Callers know a user by email either way: that is what people type.
 */
public interface UserKeys {

    /** The shop's listing that users' reviews are about: V1__keys.sql inserts it first in each schema. */
    long SHOP_LISTING = 1;

    /** A user with {@code listings} listings of their own and {@code reviews} reviews of the shop's listing. */
    void createUser(String email, String name, int listings, int reviews);

    void changeEmail(String from, String to);

    Activity activity(String email);

    /** The Postgres schema this option's tables live in. */
    String schema();

    record Activity(long listings, long reviews) {
    }
}
