package com.engineeringwithspringboot.postgres.auction;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * ❌ A transaction, at Postgres's default level (Read Committed). Two bidders can both read 90; each checks
 * its own bid against 90 and inserts it. The UPDATE's extra {@code max_bid < ?} saves the maximum (Postgres
 * re-checks it against the row's newest version after waiting for the lock), but not the bid row: a $95 bid
 * is accepted after a $100 one.
 */
@Component("read-check-write")
class ReadCheckWrite implements Bidding {

    private final JdbcClient jdbc;

    ReadCheckWrite(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public Outcome bid(long auctionId, long userId, long amount) {
        long max = jdbc.sql("SELECT max_bid FROM auctions WHERE id = ?").param(auctionId).query(Long.class).single();
        if (amount <= max) return new Outcome(false, 1);

        jdbc.sql("INSERT INTO bids (auction_id, user_id, amount, outbid) VALUES (?, ?, ?, ?)")
                .params(auctionId, userId, amount, max).update();
        jdbc.sql("UPDATE auctions SET max_bid = ? WHERE id = ? AND max_bid < ?").params(amount, auctionId, amount).update();
        return new Outcome(true, 1);
    }
}
