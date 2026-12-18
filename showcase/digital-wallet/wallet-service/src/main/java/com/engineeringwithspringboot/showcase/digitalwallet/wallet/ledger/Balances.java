package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Posted.Entry;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The {@code balances} table: the rows a movement locks, checks and changes. */
@Component
class Balances {

    /** One part of an account's balance. */
    record Part(String accountId, int part) {
    }

    record Locked(String accountId, int part, long amount) {
    }

    private final JdbcClient db;
    private final Map<String, AtomicInteger> turns = new ConcurrentHashMap<>();

    Balances(JdbcClient db) {
        this.db = db;
    }

    /** The one row a payment into an account goes to: the next part in turn, so that payments don't queue for one row. */
    Part next(Account account) {
        if (!account.split()) {
            return new Part(account.id(), 1);
        }
        var turn = turns.computeIfAbsent(account.id(), id -> new AtomicInteger()).getAndIncrement();
        return new Part(account.id(), 1 + Math.floorMod(turn, account.parts()));
    }

    /** Every row of an account: what it can spend is their sum. */
    List<Part> all(Account account) {
        return IntStream.rangeClosed(1, account.parts()).mapToObj(part -> new Part(account.id(), part)).toList();
    }

    /**
     * Locks all the rows a movement touches in one statement, in the order of their ids, whoever pays whom. Two people
     * paying each other then want the same row first: one waits, and neither holds what the other needs.
     */
    List<Locked> lock(List<Part> parts) {
        var locked = db.sql("""
                SELECT b.account_id, b.part, b.amount FROM balances b
                WHERE (b.account_id, b.part) IN (SELECT * FROM unnest(:accounts::text[], :parts::smallint[]))
                ORDER BY b.account_id, b.part
                FOR UPDATE OF b""")
                .param("accounts", parts.stream().map(Part::accountId).toArray(String[]::new))
                .param("parts", parts.stream().map(Part::part).toArray(Integer[]::new))
                .query(Locked.class).list();
        if (locked.size() != parts.size()) {
            throw new IllegalStateException("a balance is missing: wanted " + parts + ", got " + locked);
        }
        return locked;
    }

    /** Writes the entries and moves the balances by the same amounts. */
    void apply(String movementId, List<Entry> entries) {
        var accounts = entries.stream().map(Entry::accountId).toArray(String[]::new);
        var parts = entries.stream().map(Entry::part).toArray(Integer[]::new);
        var amounts = entries.stream().map(Entry::amount).toArray(Long[]::new);
        db.sql("""
                INSERT INTO entries (movement_id, account_id, part, amount)
                SELECT :movement, * FROM unnest(:accounts::text[], :parts::smallint[], :amounts::bigint[])""")
                .param("movement", movementId).param("accounts", accounts).param("parts", parts)
                .param("amounts", amounts).update();
        db.sql("""
                UPDATE balances b SET amount = b.amount + e.amount
                FROM unnest(:accounts::text[], :parts::smallint[], :amounts::bigint[]) AS e (account_id, part, amount)
                WHERE b.account_id = e.account_id AND b.part = e.part""")
                .param("accounts", accounts).param("parts", parts).param("amounts", amounts).update();
    }
}
