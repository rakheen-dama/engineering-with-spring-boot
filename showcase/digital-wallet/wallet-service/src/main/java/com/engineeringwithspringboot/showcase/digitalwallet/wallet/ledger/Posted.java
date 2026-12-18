package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import java.time.Duration;
import java.util.List;

/**
 * What became of a posting.
 *
 * @param replayed the key had been used: {@code movement} is the one it made then, and nothing moved now
 * @param entries  what was written now; empty when replayed
 * @param waited   how long it took to get the locks; zero when replayed
 */
public record Posted(Movement movement, boolean replayed, List<Entry> entries, Duration waited) {

    /** What the movement took from (below zero) or gave to one part of an account. */
    public record Entry(String accountId, int part, long amount) {
    }
}
