package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import java.util.UUID;

/**
 * Test seams: points in a posting where a system test can hold requests (to construct a race), or make the service
 * "crash" (an exception leaves what a kill -9 at that instant would). The service has no implementation; the tests
 * hand one in.
 */
public interface WalletHooks {

    enum Point {
        /** The transaction's first statement has run (at repeatable read, its snapshot is taken). Episode 4b. */
        AFTER_FIRST_STATEMENT,
        /** The first account row is locked (or read, without locks). Episode 4. */
        AFTER_FIRST_LOCK,
        /** Every row the posting needs is locked. Episodes 6 and 10. */
        AFTER_LOCKS,
        /** The payer's balance has been checked, nothing written yet. Episode 3. */
        AFTER_BALANCE_CHECK,
        /** Episode 2's two-commits option: the debit is committed, the credit not yet. */
        BETWEEN_COMMITS,
        /** Episode 12: the payer's shard has done its part (committed, or prepared), the payee's not yet. */
        CROSS_SHARD_MIDWAY
    }

    void at(Point point, UUID transactionId);
}
