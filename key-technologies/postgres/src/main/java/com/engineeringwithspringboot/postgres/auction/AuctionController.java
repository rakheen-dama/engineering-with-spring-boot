package com.engineeringwithspringboot.postgres.auction;

import static com.engineeringwithspringboot.postgres.web.Strategies.pick;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auctions")
class AuctionController {

    record Bid(long userId, long amount, long outbid) {
    }

    private final Map<String, Bidding> strategies;
    private final JdbcClient jdbc;

    AuctionController(Map<String, Bidding> strategies, JdbcClient jdbc) {
        this.strategies = strategies;
        this.jdbc = jdbc;
    }

    /** Start (or restart) an auction at a price, with no bids. */
    @PutMapping("/{id}")
    @Transactional
    void open(@PathVariable long id, @RequestParam(defaultValue = "0") long price) {
        jdbc.sql("DELETE FROM bids WHERE auction_id = ?").param(id).update();
        jdbc.sql("""
                INSERT INTO auctions (id, max_bid) VALUES (?, ?)
                ON CONFLICT (id) DO UPDATE SET max_bid = excluded.max_bid, version = 0
                """).params(id, price).update();
    }

    /** {@code curl -XPOST 'localhost:8080/auctions/1/bids?userId=7&amount=100&strategy=for-update'} */
    @PostMapping("/{id}/bids")
    Bidding.Outcome bid(@PathVariable long id, @RequestParam long userId, @RequestParam long amount,
                        @RequestParam String strategy) {
        return pick(strategies, strategy).bid(id, userId, amount);
    }

    /** The accepted bids, in the order of what they beat. Two bids that beat the same amount: the race. */
    @GetMapping("/{id}/bids")
    List<Bid> bids(@PathVariable long id) {
        return jdbc.sql("SELECT user_id, amount, outbid FROM bids WHERE auction_id = ? ORDER BY outbid, amount")
                .param(id).query(Bid.class).list();
    }
}
