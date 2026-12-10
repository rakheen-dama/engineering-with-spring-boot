package com.engineeringwithspringboot.datamodeling.integrity;

import com.engineeringwithspringboot.datamodeling.race.WriteGate;
import java.sql.SQLException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ✅ Just write. The foreign keys, the CHECK and the (user, listing) primary key refuse what is wrong, at the
 * moment of the write, for every writer. The Java side only translates a refusal into an answer.
 */
@Component("db-constraints")
class DbConstraints implements Integrity {

    private final JdbcClient jdbc;
    private final WriteGate gate;

    DbConstraints(JdbcClient jdbc, WriteGate gate) {
        this.jdbc = jdbc;
        this.gate = gate;
    }

    @Override
    public long createUser(String name) {
        return jdbc.sql("INSERT INTO db_constraints.users (name) VALUES (?) RETURNING id").param(name)
                .query(Long.class).single();
    }

    @Override
    public long createListing(long sellerId, String title, int priceCents) {
        try {
            return jdbc.sql("INSERT INTO db_constraints.listings (seller_id, title, price_cents) VALUES (?, ?, ?) RETURNING id")
                    .params(sellerId, title, priceCents).query(Long.class).single();
        } catch (DataIntegrityViolationException e) {
            throw new Refused(switch (sqlState(e)) {
                case "23514" -> "price must be positive";      // check_violation
                case "23503" -> "no seller " + sellerId;       // foreign_key_violation
                default -> "listing refused";
            });
        }
    }

    @Override
    public Outcome favourite(long userId, long listingId) {
        gate.beforeWrite("favourite");
        try {
            int added = jdbc.sql("INSERT INTO db_constraints.favourites (user_id, listing_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                    .params(userId, listingId).update();
            return added == 1 ? Outcome.ADDED : Outcome.ALREADY_THERE;
        } catch (DataIntegrityViolationException e) {
            return Outcome.REFUSED;     // no such user or listing (foreign_key_violation)
        }
    }

    @Override
    public Outcome review(long listingId, long authorId, String body) {
        gate.beforeWrite("review");
        try {
            jdbc.sql("INSERT INTO db_constraints.reviews (listing_id, author_id, body) VALUES (?, ?, ?)")
                    .params(listingId, authorId, body).update();
            return Outcome.ADDED;
        } catch (DataIntegrityViolationException e) {
            return Outcome.REFUSED;
        }
    }

    /** ON DELETE CASCADE removes the listing's favourites and reviews in the same statement. */
    @Override
    public void deleteListing(long listingId) {
        jdbc.sql("DELETE FROM db_constraints.listings WHERE id = ?").param(listingId).update();
    }

    private static String sqlState(DataIntegrityViolationException e) {
        return e.getMostSpecificCause() instanceof SQLException sql && sql.getSQLState() != null ? sql.getSQLState() : "";
    }

    @Override
    public String schema() {
        return "db_constraints";
    }
}
