package com.engineeringwithspringboot.showcase.digitalwallet.wallet.books;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.List;

/**
 * What one check of the ledger found.
 *
 * @param addsUp       nothing was found, and all balances together are 0
 * @param movements    how many were checked
 * @param outOfBalance movements whose entries don't add up to 0
 * @param differing    accounts whose balance isn't the sum of their entries
 * @param accounts     the wallet's own
 * @param peopleHold   what people and shops have together
 */
public record LedgerCheck(long id, Instant startedAt, Instant finishedAt, boolean addsUp, long movements,
                          Found outOfBalance, Found differing, long total, List<OwnAccount> accounts, long peopleHold) {

    /** @param ids the first hundred */
    public record Found(long count, List<String> ids) {
    }

    public record OwnAccount(String name, long balance) {
    }

    /** As it is stored: everything but its id and times. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Result(boolean addsUp, long movements, Found outOfBalance, Found differing, long total,
                  List<OwnAccount> accounts, long peopleHold) {
    }

    static LedgerCheck of(long id, Instant startedAt, Instant finishedAt, Result found) {
        return new LedgerCheck(id, startedAt, finishedAt, found.addsUp(), found.movements(), found.outOfBalance(),
                found.differing(), found.total(), found.accounts(), found.peopleHold());
    }
}
