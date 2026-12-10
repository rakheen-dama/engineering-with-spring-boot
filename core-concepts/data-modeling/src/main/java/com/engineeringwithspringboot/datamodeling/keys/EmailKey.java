package com.engineeringwithspringboot.datamodeling.keys;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** ❌ The email is the primary key, so every listing and review holds a copy of it. */
@Component("email-key")
class EmailKey implements UserKeys {

    private final JdbcClient jdbc;

    EmailKey(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void createUser(String email, String name, int listings, int reviews) {
        jdbc.sql("INSERT INTO email_key.users (email, name) VALUES (?, ?)").params(email, name).update();
        jdbc.sql("""
                INSERT INTO email_key.listings (seller_email, title)
                SELECT ?, 'Listing ' || n FROM generate_series(1, ?) AS n
                """).params(email, listings).update();
        jdbc.sql("""
                INSERT INTO email_key.reviews (listing_id, author_email, body)
                SELECT (SELECT id FROM email_key.listings WHERE seller_email = 'shop@example.com'), ?, 'Review ' || n
                FROM generate_series(1, ?) AS n
                """).params(email, reviews).update();
    }

    /** One statement here; ON UPDATE CASCADE then rewrites every listing and review that holds the old address. */
    @Override
    @Transactional
    public void changeEmail(String from, String to) {
        jdbc.sql("UPDATE email_key.users SET email = ? WHERE email = ?").params(to, from).update();
    }

    @Override
    public Activity activity(String email) {
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM email_key.listings WHERE seller_email = :email) AS listings,
                       (SELECT count(*) FROM email_key.reviews WHERE author_email = :email) AS reviews
                """).param("email", email).query(Activity.class).single();
    }

    @Override
    public String schema() {
        return "email_key";
    }
}
