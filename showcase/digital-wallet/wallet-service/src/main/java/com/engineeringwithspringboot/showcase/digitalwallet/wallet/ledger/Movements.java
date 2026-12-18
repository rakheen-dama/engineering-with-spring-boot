package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The {@code movements} table: one row per movement, found again by the key of the request that asked for it. */
@Component
class Movements {

    /** A movement, and what its request was: the same key with another request isn't a repeat. */
    record Earlier(Movement movement, String requestHash) {
    }

    private static final String COLUMNS = """
            id, kind, from_account, to_account, owner_account, amount, note, reference, created_at, request_hash""";

    private final JdbcClient db;

    Movements(JdbcClient db) {
        this.db = db;
    }

    /**
     * Writes the movement down and, with that, claims its key. Empty when the key has been used, or when this step of a
     * top-up or cash-out has been taken. While another request with this key or for this step is still at work, this waits
     * for it to end: committed, it was first; rolled back, it is ours. No constraint is named: of two copies at the
     * same moment, the second may meet "each step once" before it meets the key.
     */
    Optional<Movement> claim(String id, Posting posting) {
        return db.sql("""
                INSERT INTO movements (id, kind, from_account, to_account, owner_account, amount, note, reference,
                                       key_owner, idempotency_key, request_hash)
                VALUES (:id, :kind, :from, :to, :owner, :amount, :note, :reference, :keyOwner, :key, :hash)
                ON CONFLICT DO NOTHING
                RETURNING\s""" + COLUMNS)
                .param("id", id).param("kind", posting.kind().key()).param("from", posting.from().id())
                .param("to", posting.to().id()).param("owner", posting.owner().id()).param("amount", posting.amount())
                .param("note", posting.note()).param("reference", posting.reference())
                .param("keyOwner", posting.key().owner()).param("key", posting.key().value())
                .param("hash", posting.hash())
                .query(Movements::read).optional().map(Earlier::movement);
    }

    Optional<Earlier> withKey(IdempotencyKey key) {
        return db.sql("SELECT " + COLUMNS + " FROM movements WHERE key_owner = :owner AND idempotency_key = :key")
                .param("owner", key.owner()).param("key", key.value()).query(Movements::read).optional();
    }

    /** Every step of a top-up or cash-out, whatever its key. */
    List<Movement> of(String reference) {
        return db.sql("SELECT " + COLUMNS + " FROM movements WHERE reference = :reference ORDER BY created_at, id")
                .param("reference", reference).query(Movements::read).list().stream().map(Earlier::movement).toList();
    }

    private static Earlier read(ResultSet row, int number) throws SQLException {
        return new Earlier(new Movement(row.getString("id"), Kind.of(row.getString("kind")),
                row.getString("from_account"), row.getString("to_account"), row.getString("owner_account"),
                row.getLong("amount"), row.getString("note"), row.getString("reference"),
                row.getObject("created_at", OffsetDateTime.class).toInstant()), row.getString("request_hash"));
    }
}
