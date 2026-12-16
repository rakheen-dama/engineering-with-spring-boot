package com.engineeringwithspringboot.digitalwallet.wallet;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The episodes' options (❌ = broken on purpose), and the service's settings.
 *
 * @param posting       episode 2: {@code two-commits} ❌ | {@code one-transaction}
 * @param locking       episode 3: {@code none} ❌ | {@code for-update}
 * @param lockOrder     episode 4: {@code request} ❌ | {@code sorted}
 * @param isolation     episode 4b: {@code repeatable-read} ❌ | {@code read-committed}
 * @param idempotency   episode 5: {@code none} ❌ | {@code check-first} ❌ | {@code unique-key}
 * @param notifications episode 6: {@code inline} ❌ | {@code outbox}
 * @param hotAccounts   episode 10: {@code locked} ❌ | {@code sub-accounts} | {@code async-balance}
 * @param balanceReads  episode 11: {@code primary} | {@code replica} ❌ | {@code replica-lsn}
 * @param crossShard    episode 12: {@code two-commits} ❌ | {@code two-phase} ❌ | {@code saga}
 * @param shards        how many databases the ledger is split over (1, or 4 in episode 12)
 * @param instanceId    this instance's own, stable name: episode 12's two-phase coordinator recovers only the
 *                      transactions it prepared itself, never another running instance's
 */
@ConfigurationProperties("wallet")
public record WalletProperties(Posting posting, Locking locking, LockOrder lockOrder, Isolation isolation,
                               Idempotency idempotency, Notify notifications, HotAccounts hotAccounts,
                               BalanceReads balanceReads, CrossShard crossShard, int shards, int hotAccountSlots,
                               Duration applyInterval, Duration relayInterval, String topic,
                               NotificationService notificationService, Replica replica, String instanceId) {

    /** Checked when the properties bind, before any account (or sub-account) is made. */
    public WalletProperties {
        if (shards < 1 || shards > 4) {
            throw new IllegalArgumentException("wallet.shards must be 1 to 4 (postgres/init.sql makes shards 1-3), not " + shards);
        }
        if (hotAccountSlots < 1) {
            throw new IllegalArgumentException("wallet.hot-account-slots must be at least 1, not " + hotAccountSlots);
        }
        if (instanceId == null || instanceId.isBlank() || instanceId.contains(":")) {
            throw new IllegalArgumentException("wallet.instance-id must be set, without ':'");
        }
    }

    public enum Posting { TWO_COMMITS, ONE_TRANSACTION }

    public enum Locking { NONE, FOR_UPDATE }

    public enum LockOrder { REQUEST, SORTED }

    public enum Isolation { REPEATABLE_READ, READ_COMMITTED }

    public enum Idempotency { NONE, CHECK_FIRST, UNIQUE_KEY }

    public enum Notify { INLINE, OUTBOX }

    public enum HotAccounts { LOCKED, SUB_ACCOUNTS, ASYNC_BALANCE }

    public enum BalanceReads { PRIMARY, REPLICA, REPLICA_LSN }

    public enum CrossShard { TWO_COMMITS, TWO_PHASE, SAGA }

    /** Episode 6's inline option: notification-service's address, and how long a call may take. */
    public record NotificationService(URI url, Duration timeout) {
    }

    /** Episode 11: the streaming replica (shard 0's database there), and how long a read waits for it to catch up. */
    public record Replica(String url, Duration replayWait) {
    }

    public org.springframework.transaction.annotation.Isolation springIsolation() {
        return isolation == Isolation.REPEATABLE_READ
                ? org.springframework.transaction.annotation.Isolation.REPEATABLE_READ
                : org.springframework.transaction.annotation.Isolation.READ_COMMITTED;
    }
}
