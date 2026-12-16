package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import java.util.List;

/** Where a leg lands: which rows it locks and writes (episode 10 decides for hot accounts). */
public sealed interface Target {

    Leg leg();

    /** The rows to lock; none for a pending posting. */
    List<String> rows();

    /** One row; {@code check}: the leg is a debit that must not overdraw it. */
    record OneRow(Leg leg, String row, boolean check) implements Target {
        public List<String> rows() {
            return List.of(row);
        }
    }

    /** A checked debit of a hot account split into sub-accounts: taken from its rows until it is covered. */
    record Draw(Leg leg, List<String> rows) implements Target {
    }

    /** Written to the ledger now, added to the account's cached balance later (no lock now). */
    record Pending(Leg leg, String account) implements Target {
        public List<String> rows() {
            return List.of();
        }
    }
}
