package com.engineeringwithspringboot.digitalwallet.wallet.account;

import com.engineeringwithspringboot.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import com.engineeringwithspringboot.digitalwallet.wallet.web.ApiException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;

/** Accounts: opening one, what kind it is, and its balance (the cached balances of its rows, plus pending postings). */
@Component
public class Accounts {

    /** What a posting needs to know about an account before it touches it. */
    public record Meta(String id, boolean hot, boolean allowNegative, boolean frozen) {
    }

    public record Account(String id, String userId, int shard, boolean hot, boolean created) {
    }

    /**
     * @param balance what the account holds now (its row and any sub-accounts' rows)
     * @param pending credits and debits written to the ledger but not yet in the cached balance (episode 10's
     *                async-balance option; not spendable until applied)
     */
    public record Balance(String accountId, long balance, long pending, String servedBy) {
    }

    private final Shards shards;
    private final WalletProperties properties;
    private final Map<String, List<String>> children = new ConcurrentHashMap<>();

    Accounts(Shards shards, WalletProperties properties) {
        this.shards = shards;
        this.properties = properties;
    }

    /** Opens the user's account (one per user; asking again returns the one they have). */
    public Account open(String userId, boolean hot) {
        var shard = shards.forUser(userId);
        var id = AccountIds.newUserAccount(shard.index());
        return shard.inTransaction(Isolation.READ_COMMITTED, () -> {
            var inserted = shard.db().sql("""
                    INSERT INTO accounts (id, user_id, kind, hot) VALUES (:id, :user, 'USER', :hot)
                    ON CONFLICT (user_id) WHERE kind = 'USER' AND parent_id IS NULL DO NOTHING""")
                    .param("id", id).param("user", userId).param("hot", hot).update();
            if (inserted == 0) {
                var existing = shard.db().sql("""
                        SELECT id, hot FROM accounts WHERE user_id = :user AND kind = 'USER' AND parent_id IS NULL""")
                        .param("user", userId).query((rs, n) -> new Account(rs.getString("id"), userId, shard.index(),
                                rs.getBoolean("hot"), false)).single();
                return existing;
            }
            if (hot) {
                createSubAccounts(shard.db(), id, "USER", false);
            }
            return new Account(id, userId, shard.index(), hot, true);
        });
    }

    /** Episode 10: a hot account's sub-accounts, made with it (whichever option runs, so switching is safe). */
    public void createSubAccounts(JdbcClient db, String parent, String kind, boolean allowNegative) {
        for (int n = 1; n <= properties.hotAccountSlots(); n++) {
            db.sql("""
                    INSERT INTO accounts (id, kind, parent_id, allow_negative) VALUES (:id, :kind, :parent, :negative)
                    ON CONFLICT (id) DO NOTHING""")
                    .param("id", AccountIds.child(parent, n)).param("kind", kind).param("parent", parent)
                    .param("negative", allowNegative).update();
        }
    }

    public Map<String, Meta> meta(JdbcClient db, Collection<String> ids) {
        var found = db.sql("SELECT id, hot, allow_negative, frozen FROM accounts WHERE id IN (:ids)")
                .param("ids", ids).query(Meta.class).list().stream()
                .collect(Collectors.toMap(Meta::id, Function.identity()));
        for (var id : ids) {
            if (!found.containsKey(id)) {
                throw ApiException.notFound("no account " + id);
            }
        }
        return found;
    }

    /** A hot account's sub-accounts, in id order (they never change, so they are read once). */
    public List<String> subAccounts(JdbcClient db, String parent) {
        return children.computeIfAbsent(parent, p -> db.sql("SELECT id FROM accounts WHERE parent_id = :p ORDER BY id")
                .param("p", p).query(String.class).list());
    }

    public Balance balance(JdbcClient db, String accountId, String servedBy) {
        var rows = db.sql("SELECT balance FROM accounts WHERE id = :id OR parent_id = :id")
                .param("id", accountId).query(Long.class).list();
        if (rows.isEmpty()) {
            throw ApiException.notFound("no account " + accountId);
        }
        var pending = db.sql("SELECT coalesce(sum(delta), 0) FROM pending_postings WHERE account_id = :id")
                .param("id", accountId).query(Long.class).single();
        return new Balance(accountId, rows.stream().mapToLong(Long::longValue).sum(), pending, servedBy);
    }

    public void freeze(Shard shard, String accountId) {
        if (shard.db().sql("UPDATE accounts SET frozen = true WHERE id = :id").param("id", accountId).update() == 0) {
            throw ApiException.notFound("no account " + accountId);
        }
    }
}
