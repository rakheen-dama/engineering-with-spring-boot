package com.engineeringwithspringboot.datamodeling.keys;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** ✅ A generated id is the key. Listings and reviews point at the id; the email lives in one row. */
@Component("surrogate-key")
class SurrogateKey implements UserKeys {

    private final JdbcClient jdbc;

    SurrogateKey(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void createUser(String email, String name, int listings, int reviews) {
        long id = jdbc.sql("INSERT INTO surrogate_key.users (email, name) VALUES (?, ?) RETURNING id")
                .params(email, name).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO surrogate_key.listings (seller_id, title)
                SELECT ?, 'Listing ' || n FROM generate_series(1, ?) AS n
                """).params(id, listings).update();
        jdbc.sql("""
                INSERT INTO surrogate_key.reviews (listing_id, author_id, body)
                SELECT (SELECT l.id FROM surrogate_key.listings l JOIN surrogate_key.users u ON u.id = l.seller_id
                        WHERE u.email = 'shop@example.com'), ?, 'Review ' || n
                FROM generate_series(1, ?) AS n
                """).params(id, reviews).update();
    }

    @Override
    @Transactional
    public void changeEmail(String from, String to) {
        jdbc.sql("UPDATE surrogate_key.users SET email = ? WHERE email = ?").params(to, from).update();
    }

    @Override
    public Activity activity(String email) {
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM surrogate_key.listings l JOIN surrogate_key.users u ON u.id = l.seller_id
                        WHERE u.email = :email) AS listings,
                       (SELECT count(*) FROM surrogate_key.reviews r JOIN surrogate_key.users u ON u.id = r.author_id
                        WHERE u.email = :email) AS reviews
                """).param("email", email).query(Activity.class).single();
    }

    @Override
    public String schema() {
        return "surrogate_key";
    }
}
