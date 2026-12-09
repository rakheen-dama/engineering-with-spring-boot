package com.engineeringwithspringboot.postgres.auction;

/**
 * Episode 6: place a bid. It is accepted only if it beats the auction's current maximum, and then it is the
 * new maximum. Every accepted bid records the maximum it beat ({@code bids.outbid}), so afterwards the
 * accepted bids must form one chain: each beat the one accepted just before it.
 */
public interface Bidding {

    /** @param attempts transactions it took; more than one means Postgres (or the version check) made it retry */
    record Outcome(boolean accepted, int attempts) {
    }

    Outcome bid(long auctionId, long userId, long amount);
}
