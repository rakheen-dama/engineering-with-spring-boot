package com.engineeringwithspringboot.postgres.auction;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.Race;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@PostgresIntegrationTest
public abstract class BiddingContractTest {

    static final long AUCTION = 1;
    static final int BIDDERS = 100;

    record Accepted(long amount, long outbid) {
    }

    @Autowired Map<String, Bidding> strategies;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    @BeforeEach
    void openAuction() {
        jdbc.sql("TRUNCATE bids").update();
        jdbc.sql("DELETE FROM auctions").update();
        jdbc.sql("INSERT INTO auctions (id, max_bid) VALUES (?, 0)").param(AUCTION).update();
    }

    @Test
    void acceptedBidsFormOneChain() throws Exception {
        // Bids of $1..$100, in a shuffled (but repeatable) order, all at once.
        var amounts = new ArrayList<>(LongStream.rangeClosed(1, BIDDERS).boxed().toList());
        Collections.shuffle(amounts, new Random(42));
        var attempts = new AtomicInteger();
        Race.run(BIDDERS, bidder -> attempts.addAndGet(
                strategies.get(strategy()).bid(AUCTION, bidder, amounts.get(bidder)).attempts()));

        var accepted = jdbc.sql("SELECT amount, outbid FROM bids WHERE auction_id = ? ORDER BY amount")
                .param(AUCTION).query(Accepted.class).list();
        long maxBid = jdbc.sql("SELECT max_bid FROM auctions WHERE id = ?").param(AUCTION).query(Long.class).single();
        var retries = attempts.get() - BIDDERS;

        // Each accepted bid beat exactly the one accepted before it: 0 -> a -> b -> ... -> 100.
        var expectedOutbids = new ArrayList<Long>(List.of(0L));
        accepted.stream().limit(accepted.size() - 1L).forEach(bid -> expectedOutbids.add(bid.amount()));
        assertThat(accepted.stream().map(Accepted::outbid).toList())
                .as("what each accepted bid (by amount) beat; %d accepted, %d retries; bids: %s",
                        accepted.size(), retries, accepted)
                .containsExactlyElementsOf(expectedOutbids);
        assertThat(maxBid).as("auctions.max_bid").isEqualTo(BIDDERS);
    }
}
