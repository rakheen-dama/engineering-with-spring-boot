package com.engineeringwithspringboot.datamodeling.integrity;

import com.engineeringwithspringboot.datamodeling.race.WriteGate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * ❌ Every rule is checked in Java, then the row is written. Two problems: the check and the write are separate
 * statements, so another request can change things in between; and any writer that isn't this class (an import
 * job, a script, another service) skips the checks entirely.
 */
@Component("app-checks")
class AppChecks implements Integrity {

    private final JdbcClient jdbc;
    private final WriteGate gate;

    AppChecks(JdbcClient jdbc, WriteGate gate) {
        this.jdbc = jdbc;
        this.gate = gate;
    }

    @Override
    public long createUser(String name) {
        return jdbc.sql("INSERT INTO app_checks.users (name) VALUES (?) RETURNING id").param(name)
                .query(Long.class).single();
    }

    @Override
    public long createListing(long sellerId, String title, int priceCents) {
        if (priceCents <= 0) throw new Refused("price must be positive");
        if (!exists("users", sellerId)) throw new Refused("no seller " + sellerId);
        return jdbc.sql("INSERT INTO app_checks.listings (seller_id, title, price_cents) VALUES (?, ?, ?) RETURNING id")
                .params(sellerId, title, priceCents).query(Long.class).single();
    }

    @Override
    public Outcome favourite(long userId, long listingId) {
        if (!exists("users", userId) || !exists("listings", listingId)) return Outcome.REFUSED;
        boolean already = jdbc.sql("SELECT EXISTS (SELECT 1 FROM app_checks.favourites WHERE user_id = ? AND listing_id = ?)")
                .params(userId, listingId).query(Boolean.class).single();
        if (already) return Outcome.ALREADY_THERE;
        gate.beforeWrite("favourite");
        jdbc.sql("INSERT INTO app_checks.favourites (user_id, listing_id) VALUES (?, ?)").params(userId, listingId).update();
        return Outcome.ADDED;
    }

    @Override
    public Outcome review(long listingId, long authorId, String body) {
        if (!exists("listings", listingId) || !exists("users", authorId)) return Outcome.REFUSED;
        gate.beforeWrite("review");
        jdbc.sql("INSERT INTO app_checks.reviews (listing_id, author_id, body) VALUES (?, ?, ?)")
                .params(listingId, authorId, body).update();
        return Outcome.ADDED;
    }

    @Override
    @Transactional
    public void deleteListing(long listingId) {
        jdbc.sql("DELETE FROM app_checks.reviews WHERE listing_id = ?").param(listingId).update();
        jdbc.sql("DELETE FROM app_checks.favourites WHERE listing_id = ?").param(listingId).update();
        jdbc.sql("DELETE FROM app_checks.listings WHERE id = ?").param(listingId).update();
    }

    private boolean exists(String table, long id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM app_checks." + table + " WHERE id = ?)").param(id)
                .query(Boolean.class).single();
    }

    @Override
    public String schema() {
        return "app_checks";
    }
}
