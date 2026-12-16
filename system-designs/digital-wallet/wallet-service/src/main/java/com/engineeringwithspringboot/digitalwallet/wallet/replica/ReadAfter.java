package com.engineeringwithspringboot.digitalwallet.wallet.replica;

import com.engineeringwithspringboot.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.digitalwallet.wallet.WalletProperties.BalanceReads;
import com.engineeringwithspringboot.digitalwallet.wallet.account.Accounts;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Episode 11: where balance reads go.
 * <ul>
 *   <li>{@code primary}: every read on the primary (the baseline);
 *   <li>{@code replica} ❌: every read on the replica, which is behind by its replication lag. Right after a transfer
 *       the payer can see the balance from before it;
 *   <li>{@code replica-lsn}: a write answers with the primary's WAL position ({@code Wallet-Read-After}); a read that
 *       sends it back goes to the replica once the replica has replayed that far (waiting up to
 *       {@code replay-wait}), and to the primary if it hasn't. Reads without a token, or with one already replayed,
 *       stay on the replica.
 * </ul>
 */
@Component
public class ReadAfter {

    public static final String HEADER = "Wallet-Read-After";

    private final WalletProperties properties;
    private final Shards shards;
    private final Accounts accounts;
    private final Replica replica;

    ReadAfter(WalletProperties properties, Shards shards, Accounts accounts, Replica replica) {
        this.properties = properties;
        this.shards = shards;
        this.accounts = accounts;
        this.replica = replica;
    }

    /** The token for a write just committed on this account's shard (none when reads stay on the primary). */
    public Optional<String> token(String accountId) {
        if (properties.balanceReads() == BalanceReads.PRIMARY) {
            return Optional.empty();
        }
        return Optional.of(shards.ofAccount(accountId).walPosition());
    }

    public Accounts.Balance balance(String accountId, String token) {
        var shard = shards.ofAccount(accountId);
        return switch (properties.balanceReads()) {
            case PRIMARY -> accounts.balance(shard.db(), accountId, "primary");
            case REPLICA -> accounts.balance(replica.db(shard), accountId, "replica");
            case REPLICA_LSN -> token == null || replica.caughtUp(shard, token, properties.replica().replayWait())
                    ? fromReplicaOrPrimary(shard, accountId)
                    : accounts.balance(shard.db(), accountId, "primary");
        };
    }

    /** The replica's answer, or the primary's if the replica fails or is too slow (its 1 s statement timeout). */
    private Accounts.Balance fromReplicaOrPrimary(com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard shard,
                                                  String accountId) {
        try {
            return accounts.balance(replica.db(shard), accountId, "replica");
        } catch (org.springframework.dao.DataAccessException e) {
            return accounts.balance(shard.db(), accountId, "primary");
        }
    }
}
